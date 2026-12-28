import base64
import sqlite3
import tempfile
import time
import unittest
import uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest.mock import AsyncMock, patch
from zoneinfo import ZoneInfo

from starlette.applications import Starlette
from starlette.testclient import TestClient

from test_telegram_auth import SCHEMA, _Routes
import auth
import rhythm
import rhythm_providers


class RhythmScheduleTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.path = Path(temporary.name) / "core.db"
        with sqlite3.connect(self.path) as db:
            db.executescript(SCHEMA)
        self.uid, self.other, self.admin = (str(uuid.uuid4()) for _ in range(3))
        self.tokens = {}
        with rhythm.open_db(self.connect) as db, db:
            for uid in (self.uid, self.other, self.admin):
                db.execute("INSERT INTO users VALUES (?,?,?,'active','today')",
                           (uid, uid, "admin" if uid == self.admin else "user"))
                self.tokens[uid] = auth.issue_token(db, uid)
            self.mcp_token = auth.issue_token(db, self.admin, scope="mcp")
        self.request_token = self.tokens[self.uid]
        routes = _Routes()
        rhythm.install_routes(routes, self.connect, lambda: self.request_token)
        self.client = TestClient(Starlette(routes=routes.routes))
        self.addCleanup(self.client.close)
        configured = patch.object(rhythm_providers, "capabilities", return_value={"text": True, "news": True, "vk": True})
        configured.start()
        self.addCleanup(configured.stop)

    def connect(self):
        db = sqlite3.connect(self.path)
        db.execute("PRAGMA foreign_keys=ON")
        return db

    def grant(self, uid, enabled=True):
        self.request_token = self.tokens[self.admin]
        self.assertEqual(self.client.put("/api/v1/admin/rhythm/access", json={
            "user_id": uid, "enabled": enabled,
        }).status_code, 200)
        self.request_token = self.tokens[uid]

    def save(self, task_id, schedule="now"):
        return self.client.put(f"/api/v1/rhythm/tasks/{task_id}", json={
            "title": "Пост для ВК", "prompt": "Придумай тему", "minute": 540, "zone": "Europe/Moscow",
            "kind": "text", "schedule": schedule, "enabled": True,
        })

    def test_paid_access_and_mcp_scope(self):
        for token in (self.tokens[self.uid], self.mcp_token):
            self.request_token = token
            self.assertEqual(self.client.get("/api/v1/rhythm/access").status_code, 403)
            self.assertEqual(self.client.put("/api/v1/admin/rhythm/access", json={
                "user_id": self.uid, "enabled": True,
            }).status_code, 403)
        self.grant(self.uid)
        self.assertEqual(self.client.get("/api/v1/rhythm/access").status_code, 200)
        self.grant(self.uid, enabled=False)
        self.assertEqual(self.client.get("/api/v1/rhythm").status_code, 403)

    def test_run_once_and_private_results(self):
        self.grant(self.uid)
        task_id = str(uuid.uuid4())
        self.assertEqual(self.save(task_id).status_code, 200)
        self.assertEqual(self.save(task_id).status_code, 200)
        with rhythm.open_db(self.connect) as db, db:
            task = rhythm.claim(db, int(time.time()))
            self.assertEqual(task["id"], task_id)
        with rhythm.open_db(self.connect) as db, db:
            self.assertIsNone(rhythm.claim(db, int(time.time())))
        rhythm.report_stage(self.connect, task, "write")
        board = self.client.get("/api/v1/rhythm").json()
        self.assertTrue(board["tasks"][0]["running"])
        self.assertEqual(board["tasks"][0]["stage"], "write")
        with rhythm.open_db(self.connect) as db, db:
            rhythm.complete(db, task, "ready", "Готовый текст", images=(b"WEBP",) * 4)
        self.assertIsNone(self.client.get("/api/v1/rhythm").json()["tasks"][0]["stage"])
        self.assertEqual(self.save(task_id).status_code, 200)
        with rhythm.open_db(self.connect) as db, db:
            self.assertIsNone(rhythm.claim(db, int(time.time())))
        image_path = f'/api/v1/rhythm/runs/{task["run_id"]}/images/0'
        self.assertEqual(self.client.get(image_path).content, b"WEBP")
        result = self.client.get("/api/v1/rhythm").json()["runs"][0]
        self.assertEqual((result["result"], result["image_count"]), ("Готовый текст", 4))
        self.assertEqual(result["task_id"], task_id)
        events = self.client.get("/api/v1/rhythm/events?after=0").json()["events"]
        self.assertEqual(len(events), 1)
        self.assertEqual(self.client.get(f'/api/v1/rhythm/events?after={events[0]["event_id"]}').json()["events"], [])
        self.grant(self.other)
        self.assertEqual(self.client.get("/api/v1/rhythm").json()["runs"], [])
        self.assertEqual(self.client.get(image_path).status_code, 404)
        self.assertEqual(self.save(task_id).status_code, 404)

    def test_run_again_keeps_the_daily_schedule(self):
        self.grant(self.uid)
        daily_id = str(uuid.uuid4())
        repeat_id = str(uuid.uuid4())
        self.assertEqual(self.save(daily_id, schedule="daily").status_code, 200)
        daily = self.client.get("/api/v1/rhythm").json()["tasks"][0]
        self.assertEqual(self.save(repeat_id, schedule="now").status_code, 200)
        with rhythm.open_db(self.connect) as db, db:
            repeated = rhythm.claim(db, int(time.time()))
            self.assertEqual(repeated["id"], repeat_id)
        with rhythm.open_db(self.connect) as db, db:
            rhythm.complete(db, repeated, "ready", "Повтор")
        board = self.client.get("/api/v1/rhythm").json()
        self.assertEqual(next(task for task in board["tasks"] if task["id"] == daily_id), daily)
        self.assertEqual(board["runs"][0]["task_id"], repeat_id)

    def test_result_export_is_available_only_to_owner(self):
        self.grant(self.uid)
        self.assertEqual(self.save(str(uuid.uuid4())).status_code, 200)
        with rhythm.open_db(self.connect) as db, db:
            task = rhythm.claim(db, int(time.time()))
        with rhythm.open_db(self.connect) as db, db:
            rhythm.complete(db, task, "ready", "Утренняя сводка",
                            [{"title": "Источник", "url": "https://example.com/news"}])

        base = f"/api/v1/rhythm/runs/{task['run_id']}/export"
        txt = self.client.get(f"{base}/txt")
        self.assertEqual(txt.status_code, 200)
        self.assertIn("Утренняя сводка", txt.text)
        self.assertIn("https://example.com/news", txt.text)
        self.assertEqual(txt.headers["Cache-Control"], "no-store")
        self.assertTrue(txt.headers["Content-Disposition"].startswith("attachment;"))
        self.assertTrue(self.client.get(f"{base}/pdf").content.startswith(b"%PDF-"))
        self.assertTrue(self.client.get(f"{base}/docx").content.startswith(b"PK"))
        self.assertEqual(self.client.get(f"{base}/html").status_code, 400)
        self.grant(self.other)
        self.assertEqual(self.client.get(f"{base}/txt").status_code, 404)
        self.grant(self.uid, enabled=False)
        self.assertEqual(self.client.get(f"{base}/txt").status_code, 403)

    def test_daily_wall_time_and_revocation_before_execution(self):
        self.grant(self.uid)
        task_id = str(uuid.uuid4())
        self.assertEqual(self.save(task_id, schedule="daily").status_code, 200)
        first = self.client.get("/api/v1/rhythm").json()["tasks"][0]["next_at"]
        self.assertEqual(datetime.fromtimestamp(first, ZoneInfo("Europe/Moscow")).hour, 9)
        self.grant(self.uid, enabled=False)
        with rhythm.open_db(self.connect) as db, db:
            self.assertIsNone(rhythm.claim(db, first))
        self.grant(self.uid)
        with rhythm.open_db(self.connect) as db, db:
            task = rhythm.claim(db, first)
        self.assertEqual(task["id"], task_id)
        self.assertEqual(self.client.get("/api/v1/rhythm").json()["tasks"][0]["next_at"], first + 86400)

    def test_proposal_does_not_schedule_a_task(self):
        self.grant(self.uid)
        proposal = {"title": "Новости", "kind": "news", "prompt": "Новости космоса", "minute": 540,
                    "zone": "Europe/Moscow", "enabled": True, "schedule": "daily"}
        with patch.object(rhythm_providers, "propose", new_callable=AsyncMock, return_value=proposal) as planner:
            response = self.client.post("/api/v1/rhythm/plan", json={
                "instruction": "Каждое утро в 9 присылай новости космоса", "zone": "Europe/Moscow",
            })
        self.assertEqual(response.json(), proposal)
        planner.assert_awaited_once()
        self.assertEqual(self.client.get("/api/v1/rhythm").json()["tasks"], [])

    def test_chat_delegation_saves_and_reuses_an_account_scoped_task(self):
        path = f"/api/v1/rhythm/delegate/{uuid.uuid4()}"
        request = {"instruction": "Каждый день в 9 по МСК присылай новости ИИ", "zone": "Europe/Paris"}
        proposal = {"title": "Новости ИИ", "kind": "news", "prompt": "Обзор новостей ИИ", "minute": 540,
                    "zone": "Europe/Moscow", "enabled": True, "schedule": "daily"}
        with patch.object(rhythm_providers, "propose", new_callable=AsyncMock, return_value=proposal) as planner:
            self.assertEqual(self.client.post(path, json=request).status_code, 403)
            self.grant(self.uid)
            first = self.client.post(path, json=request).json()
            self.assertEqual(first["status"], "accepted")
            self.assertEqual(self.client.post(path, json=request).json(), first)
            planner.assert_awaited_once_with(self.connect, request["instruction"], "Europe/Paris", autonomous=True)
            self.assertEqual(datetime.fromtimestamp(first["next_at"], ZoneInfo(first["zone"])).hour, 9)

            self.grant(self.other)
            self.assertEqual(self.client.get("/api/v1/rhythm").json()["tasks"], [])
            second = self.client.post(path, json=request).json()
            self.assertNotEqual(second["id"], first["id"])
            self.assertEqual(self.client.get("/api/v1/rhythm").json()["tasks"][0]["id"], second["id"])

    def test_chat_delegation_starts_now_and_does_not_queue_unsupported_work(self):
        self.grant(self.uid)
        request = {"instruction": "Подготовь пост с картинками", "zone": "Europe/Moscow"}
        path = f"/api/v1/rhythm/delegate/{uuid.uuid4()}"
        with patch.object(rhythm_providers, "propose", new_callable=AsyncMock) as planner:
            for status in ("unsupported", "not_requested", "needs_details"):
                planner.return_value = {"status": status}
                self.assertEqual(self.client.post(path, json=request).json(), {"status": status})
            planner.return_value = {"title": "Пост", "kind": "vk", "prompt": "Пост с иллюстрациями", "minute": 0,
                                    "zone": "Europe/Moscow", "enabled": True, "schedule": "now", "requires_images": True}
            self.assertEqual(self.client.post(path, json=request).json(),
                             {"status": "provider_unavailable", "capability": "images"})
            self.assertEqual(self.client.get("/api/v1/rhythm").json()["tasks"], [])

            planner.return_value = {**planner.return_value, "requires_images": False}
            accepted = self.client.post(path, json={**request, "instruction": "Подготовь текст поста"}).json()
            with rhythm.open_db(self.connect) as db, db:
                task = rhythm.claim(db, int(time.time()))
                self.assertEqual(task["id"], accepted["id"])
            with rhythm.open_db(self.connect) as db, db:
                rhythm.complete(db, task, "ready", "Готовый пост")
            self.assertEqual(self.client.get("/api/v1/rhythm").json()["runs"][0]["result"], "Готовый пост")
            self.assertFalse(self.client.post(path, json=request).json()["enabled"])


class RhythmGenerationTest(unittest.IsolatedAsyncioTestCase):
    async def test_vk_uses_new_text_and_four_distinct_image_jobs(self):
        task = {"zone": "Europe/Moscow", "kind": "vk", "prompt": "Весенняя рыбалка"}
        planned = '{"post":"Вот текст","shots":["Река","Лодка","Рассвет","Рыбак"]}'
        with (patch.object(rhythm_providers, "text_result", new_callable=AsyncMock, return_value=planned) as generate,
              patch.object(rhythm_providers, "image_key", return_value="test"),
              patch.object(rhythm_providers, "generate_image", new_callable=AsyncMock, return_value=b"image") as media):
            status, result, _, images = await rhythm_providers.generate(None, task)
        generate.assert_awaited_once()
        self.assertEqual((status, result, len(images)), ("ready", "Вот текст", 4))
        self.assertEqual({call.args[0] for call in media.await_args_list}, {"Река", "Лодка", "Рассвет", "Рыбак"})

    async def test_news_links_come_from_search(self):
        task = {"zone": "Europe/Moscow", "kind": "news", "prompt": "Новости науки"}
        sources = [{"title": "Research", "url": "https://example.com/research", "snippet": "An abstract"}]
        with (patch.object(rhythm_providers, "search_key", return_value="brave"),
              patch.object(rhythm_providers, "news_sources", new_callable=AsyncMock, return_value=sources),
              patch.object(rhythm_providers, "text_result", new_callable=AsyncMock, return_value="Новость [1]") as summarize):
            status, result, links, images = await rhythm_providers.generate(None, task)
        self.assertEqual((status, result, images), ("ready", "Новость [1]", []))
        self.assertEqual(links, [{"title": "Research", "url": "https://example.com/research"}])
        self.assertIn("An abstract", summarize.await_args.args[2])


    def test_feed_formats_skip_old_or_unsafe_entries(self):
        now = datetime(2026, 12, 28, 8, tzinfo=timezone.utc)
        rss = b"""<rss version="2.0"><channel>
          <item><title>New model</title><link>https://example.com/model#release</link>
            <pubDate>Mon, 28 Dec 2026 07:00:00 GMT</pubDate>
            <description><![CDATA[<p>A release &amp; a benchmark.</p>]]></description></item>
          <item><title>Older story</title><link>https://example.com/old</link>
            <pubDate>Sat, 26 Dec 2026 08:00:00 GMT</pubDate></item>
          <item><title>Unsafe link</title><link>javascript:alert(1)</link>
            <pubDate>Mon, 28 Dec 2026 07:00:00 GMT</pubDate></item>
        </channel></rss>"""
        atom = b"""<feed xmlns="http://www.w3.org/2005/Atom"><entry>
          <title>New research</title><link rel="alternate" href="https://example.com/research"/>
          <published>2026-12-28T07:30:00Z</published><summary>A new paper.</summary>
        </entry></feed>"""
        self.assertEqual([source for _, source in rhythm_providers.parse_feed(rss, now)], [{
            "title": "New model", "url": "https://example.com/model",
            "snippet": "A release & a benchmark.", "published": "2026-12-28T07:00:00+00:00",
        }])
        self.assertEqual(rhythm_providers.parse_feed(atom, now)[0][1]["url"], "https://example.com/research")
        with self.assertRaises(ValueError):
            rhythm_providers.parse_feed(b'<!DOCTYPE rss><rss version="2.0"><channel/></rss>', now)

    async def test_rss_tolerates_unavailable_feeds_and_deduplicates(self):
        async def sample_feed(client, url, now):
            if url == "https://example.com/unavailable":
                raise ValueError("Malformed feed")
            date = now - timedelta(hours=1)
            return [(date, {
                "title": "Same story", "url": "https://example.com/article",
                "snippet": "A release", "published": date.isoformat(),
            })]

        with (patch.object(rhythm_providers, "AI_NEWS_FEEDS", (
                  "https://example.com/unavailable", "https://example.com/one", "https://example.com/two",
              )),
              patch.object(rhythm_providers, "fetch_feed", side_effect=sample_feed)):
            sources = await rhythm_providers.rss_sources()

        self.assertEqual([source["url"] for source in sources], ["https://example.com/article"])

    async def test_news_without_brave_uses_only_selected_feed_references(self):
        task = {"zone": "Europe/Moscow", "kind": "news", "prompt": "Новости ИИ"}
        sources = [
            {"title": "Funding", "url": "https://example.com/funding", "snippet": "A deal"},
            {"title": "Model", "url": "https://example.com/model", "snippet": "A release"},
        ]
        with (patch.object(rhythm_providers, "search_key", return_value=None),
              patch.object(rhythm_providers.model_gateway, "provider_key", return_value="teamo"),
              patch.object(rhythm_providers, "rss_sources", new_callable=AsyncMock, return_value=sources),
              patch.object(rhythm_providers, "news_sources", new_callable=AsyncMock) as brave,
              patch.object(rhythm_providers, "text_result", new_callable=AsyncMock,
                           return_value='{"summary":"Вышла модель.","sources":[2]}') as summarize):
            self.assertTrue(rhythm_providers.capabilities()["news"])
            status, result, links, images = await rhythm_providers.generate(None, task)
        brave.assert_not_awaited()
        self.assertEqual((status, result, images), ("ready", "Вышла модель.", []))
        self.assertEqual(links, [{"title": "Model", "url": "https://example.com/model"}])
        self.assertIn("A release", summarize.await_args.args[2])


    async def test_calculation_is_exact_without_calling_the_model(self):
        task = {"zone": "Europe/Moscow", "kind": "calculate", "prompt": "2 * 1500 + 3 * 500"}
        with patch.object(rhythm_providers, "text_result", new_callable=AsyncMock) as model:
            self.assertEqual(await rhythm_providers.generate(None, task),
                             ("ready", "2 * 1500 + 3 * 500 = 4500", [], []))
            with self.assertRaisesRegex(rhythm_providers.TaskError, "calculation_failed"):
                await rhythm_providers.generate(None, dict(task, prompt="2**2048"))
        model.assert_not_awaited()

    async def test_yandex_web_search_uses_public_links_from_its_results(self):
        xml = """<yandexsearch><response><results><grouping><group>
            <doc><url>https://example.com/news</url><title>Новая <hlword>модель</hlword></title>
              <passages><passage>Описание.</passage></passages></doc>
            <doc><url>javascript:alert(1)</url><title>Invalid link</title></doc>
        </group></grouping></results></response></yandexsearch>"""
        answer = {"rawData": base64.b64encode(xml.encode()).decode()}
        with (patch.object(rhythm_providers, "yandex_config", return_value=("test-key", "test-folder")),
              patch.object(rhythm_providers, "request_json", new_callable=AsyncMock, return_value=answer) as fetch):
            result = await rhythm_providers.wide_search("Модели ИИ")

        self.assertEqual(result, [{"url": "https://example.com/news", "title": "Новая модель", "snippet": "Описание."}])
        self.assertEqual(fetch.await_args.kwargs["json"]["folderId"], "test-folder")
        self.assertEqual(fetch.await_args.kwargs["headers"], {"Authorization": "Api-Key test-key"})

    async def test_vk_draft_is_available_without_an_image_key(self):
        task = {"zone": "Europe/Moscow", "kind": "vk", "prompt": "Весенняя рыбалка"}
        with (patch.object(rhythm_providers.model_gateway, "provider_key", return_value="teamo"),
              patch.object(rhythm_providers, "image_key", return_value=None),
              patch.object(rhythm_providers, "text_result", new_callable=AsyncMock,
                           return_value='{"post":"Новый пост","shots":["Река","Лодка","Рассвет","Рыбак"]}')):
            self.assertTrue(rhythm_providers.capabilities()["vk"])
            self.assertFalse(rhythm_providers.capabilities()["images"])
            self.assertEqual(await rhythm_providers.generate(None, task),
                             ("images_unavailable", "Новый пост", [], []))
