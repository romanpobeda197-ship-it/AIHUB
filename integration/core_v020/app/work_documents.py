"""Private, immutable exports associated with a KaitHUB conversation."""

import ast
import hashlib
import io
import json
import math
import os
import re
from contextlib import closing
from decimal import Decimal, DecimalException, localcontext
from pathlib import Path
from urllib.parse import quote
from uuid import uuid4
from xml.sax.saxutils import escape

from anyio import CapacityLimiter, to_thread
from starlette.responses import Response

from chat_history import account_transaction, checked_chat_id, response

MIME_TYPES = {
    "txt": "text/plain",
    "html": "text/html",
    "pdf": "application/pdf",
    "docx": "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "xlsx": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
}
MAX_SPEC_BYTES = 64 * 1024
MAX_FILE_BYTES = 2 * 1024 * 1024
MAX_FILES = 80
MAX_STORAGE_BYTES = 24 * 1024 * 1024
MAX_CELLS = 2500
FORMULA_TOKEN = re.compile(
    r"\$?[A-Za-z]{1,3}\$?[1-9][0-9]{0,6}|(?:[0-9]+(?:\.[0-9]+)?|\.[0-9]+)|[()+\-*/^%<>=,:]"
)
FORMULA_FUNCTION = re.compile(r"(?:SUM|AVERAGE|MIN|MAX|COUNT|COUNTA|ROUND|IF|ABS)\s*\(", re.I)
FONT_PATHS = (
    "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
    "/usr/share/fonts/dejavu-sans-fonts/DejaVuSans.ttf",
    "/usr/share/fonts/dejavu/DejaVuSans.ttf",
    "/usr/share/fonts/truetype/liberation2/LiberationSans-Regular.ttf",
    str(Path(__file__).with_name("WorkExportSans.ttf")),
)


class DocumentError(ValueError):
    def __init__(self, message, status=400):
        super().__init__(message)
        self.status = status


def init_schema(db):
    db.execute("""
        CREATE TABLE IF NOT EXISTS work_documents (
            id TEXT PRIMARY KEY NOT NULL,
            user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            chat_id TEXT NOT NULL,
            previous_id TEXT,
            name TEXT NOT NULL,
            format TEXT NOT NULL,
            spec TEXT NOT NULL,
            content BLOB NOT NULL,
            request_hash TEXT NOT NULL,
            UNIQUE (user_id, chat_id, request_hash)
        )
    """)


async def read_spec(request):
    body = bytearray()
    async for chunk in request.stream():
        if len(body) + len(chunk) > MAX_SPEC_BYTES:
            raise DocumentError("Document request too large", 413)
        body.extend(chunk)
    try:
        data = json.loads(body)
    except (ValueError, RecursionError):
        raise DocumentError("Invalid JSON") from None
    if not isinstance(data, dict):
        raise DocumentError("Expected an object")
    return data


def prepare(data):
    if set(data) - {"format", "name", "text", "sheets", "previous_id"}:
        raise DocumentError("Unknown document fields")
    kind = data.get("format")
    raw_name = data.get("name")
    if not isinstance(kind, str) or kind not in MIME_TYPES:
        raise DocumentError("Use txt, pdf, docx, xlsx or html")
    if not isinstance(raw_name, str) or any(
        c in '/\\:*?"<>|' or ord(c) < 32 or ord(c) == 127 for c in raw_name
    ):
        raise DocumentError("Invalid file name")
    name = raw_name.strip()
    suffix = f".{kind}"
    if name.lower().endswith(suffix):
        name = name[:-len(suffix)].rstrip()
    if not name or len(name.encode("utf-8")) > 152 or name.lstrip(".") != name:
        raise DocumentError("Invalid file name")
    previous = data.get("previous_id")
    if previous is not None:
        previous = checked_chat_id(previous)

    if kind == "xlsx":
        if "text" in data:
            raise DocumentError("XLSX uses sheets")
        sheets = data.get("sheets")
        if not isinstance(sheets, list) or not 1 <= len(sheets) <= 8:
            raise DocumentError("Use 1 to 8 sheets")
        cells, titles = 0, set()
        for sheet in sheets:
            if not isinstance(sheet, dict) or set(sheet) != {"name", "rows"}:
                raise DocumentError("Each sheet needs a name and rows")
            title, rows = sheet["name"], sheet["rows"]
            if (not isinstance(title, str) or not 1 <= len(title.strip()) <= 31
                    or any(c in "[]:*?/\\" or ord(c) < 32 for c in title)
                    or title.startswith("'") or title.endswith("'") or title.casefold() in titles):
                raise DocumentError("Invalid or repeated sheet name")
            titles.add(title.casefold())
            if not isinstance(rows, list) or not 1 <= len(rows) <= 500:
                raise DocumentError("Use 1 to 500 rows per sheet")
            for row in rows:
                if not isinstance(row, list) or len(row) > 40:
                    raise DocumentError("Use at most 40 columns")
                cells += len(row)
                if cells > MAX_CELLS:
                    raise DocumentError("Too many cells")
                for value in row:
                    validate_cell(value)
        spec = {"sheets": sheets}
    else:
        text = data.get("text")
        if "sheets" in data or not isinstance(text, str) or not text.strip():
            raise DocumentError("Text is required")
        if kind == "html" and len(text.encode("utf-8")) > 48 * 1024:
            raise DocumentError("Canvas HTML must be at most 48 KiB", 413)
        if any(ord(c) < 32 and c not in "\r\n\t" for c in text):
            raise DocumentError("Text contains unsupported control characters")
        spec = {"text": text}
    return kind, name + suffix, previous, spec


def validate_cell(value):
    if value is None or type(value) is bool:
        return
    if type(value) in (int, float) and abs(value) <= 1e15 and math.isfinite(value):
        return
    if not isinstance(value, str) or len(value) > 2000 or any(
        ord(c) < 32 and c not in "\r\n\t" for c in value
    ):
        raise DocumentError("Invalid spreadsheet cell")
    if value.startswith("="):
        formula = FORMULA_FUNCTION.sub("(", value[1:])
        if (len(value) > 200 or not formula.strip()
                or FORMULA_TOKEN.sub("", formula).strip()):
            raise DocumentError("Use arithmetic or supported functions such as SUM, AVERAGE and ROUND")


def paragraphs(text):
    for line in text.splitlines():
        heading = re.fullmatch(r"(#{1,3})\s+(.+)", line)
        if heading:
            yield len(heading[1]), heading[2]
        elif line.startswith(("- ", "* ")):
            yield -1, line[2:]
        else:
            yield 0, line


def find_pdf_font():
    paths = (os.environ["KAITHUB_PDF_FONT"],) if os.environ.get("KAITHUB_PDF_FONT") else FONT_PATHS
    for name in paths:
        if Path(name).is_file():
            return name
    raise DocumentError("Core has no Unicode font for PDF", 503)


def render_document(kind, spec):
    if kind in ("txt", "html"):
        return spec["text"].encode("utf-8")
    output = io.BytesIO()
    if kind == "xlsx":
        from openpyxl import Workbook
        from openpyxl.styles import Font

        book = Workbook()
        book.remove(book.active)
        for sheet in spec["sheets"]:
            page = book.create_sheet(sheet["name"])
            for index, row in enumerate(sheet["rows"], start=1):
                page.append(row)
                if index == 1:
                    for cell in page[index]:
                        cell.font = Font(bold=True)
            page.freeze_panes = "A2"
        book.save(output)
    elif kind == "docx":
        from docx import Document

        document = Document()
        for style, text in paragraphs(spec["text"]):
            if style > 0:
                document.add_heading(text, level=style)
            else:
                document.add_paragraph(text, "List Bullet" if style == -1 else None)
        document.save(output)
    else:
        from reportlab.lib.styles import ParagraphStyle
        from reportlab.pdfbase import pdfmetrics
        from reportlab.pdfbase.ttfonts import TTFont
        from reportlab.platypus import Paragraph, SimpleDocTemplate, Spacer

        font_name = "KaitHubExport"
        pdfmetrics.registerFont(TTFont(font_name, find_pdf_font()))
        styles = {
            level: ParagraphStyle(
                f"KaitHub{level}", fontName=font_name, fontSize=size, leading=size * 1.4, spaceAfter=6,
            )
            for level, size in ((-1, 11), (0, 11), (1, 22), (2, 17), (3, 14))
        }
        story = [
            Paragraph(("• " if style == -1 else "") + escape(text), styles[style])
            if text else Spacer(1, 8)
            for style, text in paragraphs(spec["text"])
        ]
        SimpleDocTemplate(output, title="KaitHUB").build(story)
    return output.getvalue()


def calculate(expression):
    if not isinstance(expression, str) or not re.fullmatch(r"[0-9.+\-*/()% \t]{1,120}", expression):
        raise DocumentError("Use arithmetic with numbers and parentheses")
    expression = expression.strip()
    operators = {
        ast.Add: lambda a, b: a + b,
        ast.Sub: lambda a, b: a - b,
        ast.Mult: lambda a, b: a * b,
        ast.Div: lambda a, b: a / b,
        ast.Mod: lambda a, b: a % b,
    }

    def evaluate(node, depth=0):
        if depth > 16:
            raise DocumentError("Expression is too complex")
        if isinstance(node, ast.Constant) and type(node.value) in (int, float):
            return Decimal(ast.get_source_segment(expression, node))
        if isinstance(node, ast.UnaryOp) and isinstance(node.op, (ast.UAdd, ast.USub)):
            value = evaluate(node.operand, depth + 1)
            return -value if isinstance(node.op, ast.USub) else value
        if isinstance(node, ast.BinOp) and type(node.op) in operators:
            return operators[type(node.op)](evaluate(node.left, depth + 1), evaluate(node.right, depth + 1))
        raise DocumentError("Unsupported arithmetic operation")

    try:
        with localcontext() as context:
            context.prec = 28
            result = evaluate(ast.parse(expression, mode="eval").body)
            return format(result.normalize(), "f")
    except (SyntaxError, DecimalException, RecursionError, ValueError):
        raise DocumentError("Invalid arithmetic expression") from None


def metadata(row):
    return {"id": row[0], "name": row[1], "format": row[2],
            "mime": MIME_TYPES[row[2]], "previous_id": row[3]}


def revision_history(db, user_id, chat_id, document_id):
    rows = db.execute("""
        SELECT id, name, format, previous_id FROM work_documents
        WHERE user_id = ? AND chat_id = ? ORDER BY rowid
    """, (user_id, chat_id)).fetchall()
    # Each parent was inserted before its children, including revisions of older versions.
    roots = {}
    for version_id, _, _, previous_id in rows:
        roots[version_id] = roots.get(previous_id, version_id)
    root = roots.get(document_id)
    return [metadata(row) for row in rows if roots[row[0]] == root]


def install_routes(mcp, connect, get_token):
    with closing(connect()) as db, db:
        init_schema(db)

    limiter = CapacityLimiter(1)
    base = "/api/v1/chats/{chat_id}/documents"

    @mcp.custom_route(base, methods=["POST"])
    async def create(request):
        try:
            chat_id = checked_chat_id(request.path_params["chat_id"])
            kind, name, previous, spec = prepare(await read_spec(request))
            encoded = json.dumps(spec, ensure_ascii=False, allow_nan=False)
            fingerprint = hashlib.sha256(json.dumps(
                [kind, name, previous, spec], sort_keys=True, ensure_ascii=False, allow_nan=False,
            ).encode("utf-8")).hexdigest()

            def find_existing(db, user_id):
                return db.execute("""
                    SELECT id, name, format, previous_id FROM work_documents
                    WHERE user_id = ? AND chat_id = ? AND request_hash = ?
                """, (user_id, chat_id, fingerprint)).fetchone()

            with account_transaction(connect, get_token) as (db, user_id):
                if user_id is None:
                    return response({"error": "Account session required"}, 401)
                existing = find_existing(db, user_id)
                if existing:
                    return response(metadata(existing))
                if previous is not None:
                    parent = db.execute("""
                        SELECT format FROM work_documents WHERE user_id = ? AND chat_id = ? AND id = ?
                    """, (user_id, chat_id, previous)).fetchone()
                    if parent is None:
                        return response({"error": "Previous version was not found"}, 404)
                    if (parent[0] == "html") != (kind == "html"):
                        return response({"error": "Canvas revisions must stay in the same format"}, 400)

            try:
                content = await to_thread.run_sync(render_document, kind, spec, limiter=limiter)
            except ImportError:
                raise DocumentError("Core document writer is unavailable", 503) from None
            if len(content) > MAX_FILE_BYTES:
                raise DocumentError("Generated file is too large", 413)

            with account_transaction(connect, get_token, write=True) as (db, current_user):
                if current_user != user_id:
                    return response({"error": "Account session required"}, 401)
                existing = find_existing(db, user_id)
                if existing:
                    return response(metadata(existing))
                count, size = db.execute("""
                    SELECT COUNT(*), COALESCE(SUM(length(spec) + length(content)), 0)
                    FROM work_documents WHERE user_id = ?
                """, (user_id,)).fetchone()
                if count >= MAX_FILES or size + len(encoded.encode("utf-8")) + len(content) > MAX_STORAGE_BYTES:
                    return response({"error": "Document storage limit reached"}, 409)
                document_id = str(uuid4())
                db.execute("""
                    INSERT INTO work_documents VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, (document_id, user_id, chat_id, previous, name, kind, encoded, content, fingerprint))
            return response(metadata((document_id, name, kind, previous)), 201)
        except DocumentError as error:
            return response({"error": str(error)}, error.status)
        except (ValueError, TypeError, AttributeError):
            return response({"error": "Invalid document data"}, 400)

    @mcp.custom_route(base + "/{document_id}", methods=["GET"])
    async def get_document(request):
        return get_saved(request, include_content=False)

    @mcp.custom_route(base + "/{document_id}/file", methods=["GET"])
    async def download(request):
        return get_saved(request, include_content=True)

    @mcp.custom_route(base + "/{document_id}/versions", methods=["GET"])
    async def versions(request):
        try:
            chat_id = checked_chat_id(request.path_params["chat_id"])
            document_id = checked_chat_id(request.path_params["document_id"])
        except (ValueError, TypeError, AttributeError):
            return response({"error": "Document not found"}, 404)
        with account_transaction(connect, get_token) as (db, user_id):
            if user_id is None:
                return response({"error": "Account session required"}, 401)
            history = revision_history(db, user_id, chat_id, document_id)
        if not history:
            return response({"error": "Document not found"}, 404)
        return response({"versions": history})

    def get_saved(request, *, include_content):
        try:
            chat_id = checked_chat_id(request.path_params["chat_id"])
            document_id = checked_chat_id(request.path_params["document_id"])
        except (ValueError, TypeError, AttributeError):
            return response({"error": "Document not found"}, 404)
        with account_transaction(connect, get_token) as (db, user_id):
            if user_id is None:
                return response({"error": "Account session required"}, 401)
            field = "content" if include_content else "spec"
            row = db.execute(f"""
                SELECT id, name, format, previous_id, {field}
                FROM work_documents WHERE user_id = ? AND chat_id = ? AND id = ?
            """, (user_id, chat_id, document_id)).fetchone()
            next_version = None
            if row is not None and not include_content and row[2] == "html":
                next_version = db.execute("""
                    SELECT id FROM work_documents
                    WHERE user_id = ? AND chat_id = ? AND previous_id = ? AND format = 'html'
                    ORDER BY rowid DESC LIMIT 1
                """, (user_id, chat_id, document_id)).fetchone()
        if row is None:
            return response({"error": "Document not found"}, 404)
        if include_content:
            disposition = "attachment; filename*=UTF-8''" + quote(row[1], safe="")
            return Response(row[4], media_type=MIME_TYPES[row[2]], headers={
                "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff",
                "Content-Disposition": disposition,
                "Content-Security-Policy": "sandbox; default-src 'none'",
            })
        return response(dict(metadata(row), spec=json.loads(row[4]),
                             next_id=next_version[0] if next_version else None))

    @mcp.custom_route("/api/v1/work/calculate", methods=["POST"])
    async def calculate_route(request):
        with account_transaction(connect, get_token) as (_, user_id):
            if user_id is None:
                return response({"error": "Account session required"}, 401)
        try:
            args = await read_spec(request)
            return response({"result": calculate(args.get("expression"))})
        except DocumentError as error:
            return response({"error": str(error)}, error.status)
