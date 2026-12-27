import sqlite3
import tempfile
import time
import unittest
import uuid
from datetime import datetime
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
        with rhythm.open_db(self.connect) as db, db:
            rhythm.complete(db, task, "ready", "Готовый текст", images=(b"WEBP",) * 4)
        self.assertEqual(self.save(task_id).status_code, 200)
        with rhythm.open_db(self.connect) as db, db:
            self.assertIsNone(rhythm.claim(db, int(time.time())))
        image_path = f'/api/v1/rhythm/runs/{task["run_id"]}/images/0'
        self.assertEqual(self.client.get(image_path).content, b"WEBP")
        result = self.client.get("/api/v1/rhythm").json()["runs"][0]
        self.assertEqual((result["result"], result["image_count"]), ("Готовый текст", 4))
        events = self.client.get("/api/v1/rhythm/events?after=0").json()["events"]
        self.assertEqual(len(events), 1)
        self.assertEqual(self.client.get(f'/api/v1/rhythm/events?after={events[0]["event_id"]}').json()["events"], [])
        self.grant(self.other)
        self.assertEqual(self.client.get("/api/v1/rhythm").json()["runs"], [])
        self.assertEqual(self.client.get(image_path).status_code, 404)
        self.assertEqual(self.save(task_id).status_code, 404)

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
        with (patch.object(rhythm_providers, "news_sources", new_callable=AsyncMock, return_value=sources),
              patch.object(rhythm_providers, "text_result", new_callable=AsyncMock, return_value="Новость [1]") as summarize):
            status, result, links, images = await rhythm_providers.generate(None, task)
        self.assertEqual((status, result, images), ("ready", "Новость [1]", []))
        self.assertEqual(links, [{"title": "Research", "url": "https://example.com/research"}])
        self.assertIn("An abstract", summarize.await_args.args[2])
