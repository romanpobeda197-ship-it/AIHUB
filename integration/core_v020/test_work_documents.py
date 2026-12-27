import io
import sqlite3
import tempfile
import unittest
from contextlib import closing
from pathlib import Path
from uuid import uuid4

from docx import Document
from openpyxl import load_workbook
from starlette.applications import Starlette
from starlette.testclient import TestClient

from test_model_catalog import Routes, SCHEMA
import admin_api
import auth
import tool_registry


class WorkDocumentsTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        path = str(Path(directory.name) / "core.db")

        def connect():
            return sqlite3.connect(path)

        with closing(connect()) as db, db:
            db.executescript(SCHEMA)
            tool_registry.init_schema(db)
            for user in ("a", "b"):
                db.execute("INSERT INTO users VALUES (?, ?, 'user', 'active', 'test')", (user, user))
            self.tokens = {user: auth.issue_token(db, user) for user in ("a", "b")}
            self.tokens["mcp"] = auth.issue_token(db, "a", scope="mcp")
        routes = Routes()
        self.token = None
        admin_api.install_routes(routes, connect, lambda: self.token)
        self.client = TestClient(Starlette(routes=routes.routes))
        self.addCleanup(self.client.close)
        self.base = f"/api/v1/chats/{uuid4()}/documents"

    def call(self, account, method, path, **kwargs):
        self.token = self.tokens.get(account)
        return self.client.request(method, path, **kwargs)

    def test_txt_revisions_are_private_chat_bound_and_idempotent(self):
        original = {"name": "План", "format": "txt", "text": "Первая версия"}
        self.assertEqual(self.call(None, "POST", self.base, json=original).status_code, 401)
        self.assertEqual(self.call("mcp", "POST", self.base, json=original).status_code, 401)
        created = self.call("a", "POST", self.base, json=original)
        self.assertEqual(created.status_code, 201)
        first = created.json()["id"]
        path = f"{self.base}/{first}"
        self.assertEqual(self.call("a", "POST", self.base, json=original).json()["id"], first)
        self.assertEqual(self.call("b", "GET", path).status_code, 404)
        self.assertEqual(self.call("b", "GET", path + "/file").status_code, 404)
        changed = dict(original, text="Вторая версия", previous_id=first)
        self.assertEqual(self.call("b", "POST", self.base, json=changed).status_code, 404)
        self.assertEqual(self.call("a", "POST", f"/api/v1/chats/{uuid4()}/documents", json=changed).status_code, 404)
        revision = self.call("a", "POST", self.base, json=changed)
        self.assertEqual(revision.status_code, 201)
        self.assertNotEqual(revision.json()["id"], first)
        self.assertEqual(revision.json()["previous_id"], first)
        self.assertEqual(self.call("a", "GET", path).json()["spec"]["text"], "Первая версия")
        self.assertEqual(self.call("a", "GET", path + "/file").content, "Первая версия".encode())

    def render(self, spec):
        receipt = self.call("a", "POST", self.base, json=spec)
        self.assertEqual(receipt.status_code, 201, receipt.text)
        reply = self.call("a", "GET", f"{self.base}/{receipt.json()['id']}/file")
        self.assertEqual(reply.status_code, 200)
        return reply.content

    def test_docx_preserves_cyrillic_heading_and_bullets(self):
        content = self.render({"name": "Отчёт", "format": "docx", "text": "# Заголовок\n- Пункт"})
        paragraphs = Document(io.BytesIO(content)).paragraphs
        self.assertEqual([(p.text, p.style.name) for p in paragraphs],
                         [("Заголовок", "Heading 1"), ("Пункт", "List Bullet")])

    def test_pdf_embeds_unicode_font(self):
        content = self.render({"name": "Отчёт", "format": "pdf", "text": "# Кириллица\nОтчёт о работе"})
        self.assertTrue(content.startswith(b"%PDF-"))
        self.assertIn(b"/ToUnicode", content)

    def test_xlsx_preserves_multiple_sheets_real_numbers_and_formulas(self):
        content = self.render({"name": "Данные", "format": "xlsx", "sheets": [
            {"name": "Итоги", "rows": [["Сумма"], [2.5], [30], ["=SUM(A2:A3)"]]},
            {"name": "Прочее", "rows": [["Доход"]]},
        ]})
        book = load_workbook(io.BytesIO(content))
        self.assertEqual(book.sheetnames, ["Итоги", "Прочее"])
        self.assertEqual(book["Итоги"]["A2"].value, 2.5)
        self.assertEqual(book["Итоги"]["A4"].value, "=SUM(A2:A3)")
        self.assertEqual(book["Итоги"]["A4"].data_type, "f")
        self.assertEqual(book["Прочее"]["A1"].value, "Доход")

    def test_canvas_versions_keep_html_and_link_both_directions(self):
        v1 = {"name": "Калькулятор", "format": "html", "text": "<button>Посчитать</button>"}
        first = self.call("a", "POST", self.base, json=v1)
        self.assertEqual(first.status_code, 201)
        first_id = first.json()["id"]
        v2 = dict(v1, text="<button>Посчитать НДС</button>", previous_id=first_id)
        second = self.call("a", "POST", self.base, json=v2)
        self.assertEqual(second.status_code, 201)
        second_id = second.json()["id"]

        old_path = f"{self.base}/{first_id}"
        new_path = f"{self.base}/{second_id}"
        self.assertEqual(self.call("a", "GET", old_path).json()["next_id"], second_id)
        self.assertEqual(self.call("a", "GET", new_path).json()["previous_id"], first_id)
        self.assertEqual(self.call("a", "GET", old_path).json()["spec"]["text"], v1["text"])
        self.assertEqual(self.call("a", "GET", new_path).json()["spec"]["text"], v2["text"])
        self.assertEqual(self.call("a", "GET", new_path + "/versions").json(),
                         {"versions": [first.json(), second.json()]})
        self.assertEqual(self.call("b", "GET", new_path).status_code, 404)
        self.assertEqual(self.call("a", "POST", self.base, json=dict(v2, format="txt")).status_code, 400)
        self.assertEqual(self.call("a", "POST", self.base, json=dict(v1, text="x" * (49 * 1024))).status_code, 413)
        download = self.call("a", "GET", new_path + "/file")
        self.assertEqual(download.content, v2["text"].encode())
        self.assertIn("attachment", download.headers["Content-Disposition"])
        self.assertIn("sandbox", download.headers["Content-Security-Policy"])

    def test_version_history_keeps_alternate_revisions_and_is_private(self):
        def create(text, previous_id=None, file_format="txt"):
            spec = {"name": "План", "format": file_format, "text": text, "previous_id": previous_id}
            result = self.call("a", "POST", self.base, json=spec)
            self.assertEqual(result.status_code, 201, result.text)
            return result.json()

        first = create("Первая версия")
        unrelated = create("Самостоятельный документ")
        second = create("Вторая версия", first["id"], "docx")
        third = create("Правка второй", second["id"])
        alternative = create("Правка первой", first["id"])
        expected = {"versions": [first, second, third, alternative]}
        for item in expected["versions"]:
            history = self.call("a", "GET", f"{self.base}/{item['id']}/versions")
            self.assertEqual(history.status_code, 200)
            self.assertEqual(history.json(), expected)
            self.assertEqual(history.headers["Cache-Control"], "no-store")
        path = f"{self.base}/{alternative['id']}/versions"
        self.assertEqual(self.call("b", "GET", path).status_code, 404)
        self.assertEqual(self.call("mcp", "GET", path).status_code, 401)
        self.assertEqual(self.call(None, "GET", path).status_code, 401)
        other_chat = f"/api/v1/chats/{uuid4()}/documents/{alternative['id']}/versions"
        self.assertEqual(self.call("a", "GET", other_chat).status_code, 404)
        separate = self.call("a", "GET", f"{self.base}/{unrelated['id']}/versions")
        self.assertEqual(separate.json(), {"versions": [unrelated]})

    def test_formula_and_calculator_do_not_execute_remote_or_arbitrary_operations(self):
        for bad in (
            {"name": "../x", "format": "txt", "text": "text"},
            {"name": "x", "format": "xlsx", "sheets": [{"name": "Лист", "rows": [
                ['=WEBSERVICE("https://example.com")'],
            ]}]},
            {"name": "x", "format": "xlsx", "sheets": [{"name": "A", "rows": [["=[Book.xlsx]Sheet!A1"]]}]},
        ):
            self.assertEqual(self.call("a", "POST", self.base, json=bad).status_code, 400)
        calc = "/api/v1/work/calculate"
        self.assertEqual(self.call("a", "POST", calc, json={"expression": "(2.5 + 2.5) * 2"}).json(),
                         {"result": "10"})
        self.assertEqual(self.call("a", "POST", calc, json={"expression": "2**2048"}).status_code, 400)
        self.assertEqual(self.call("a", "POST", calc, json={"expression": "2/0"}).status_code, 400)
