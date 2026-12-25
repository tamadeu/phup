"""Testa o envio contra uma loja de mentira: python3 -m unittest discover android/loja"""

import copy
import json
import os
import threading
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer

import play


class Store(BaseHTTPRequestHandler):
    tracks, pending, code, draft_app, refuse = {}, {}, 22, False, None
    seen = []

    def log_message(self, *_):
        pass

    def answer(self, status, body):
        data = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def handle_call(self):
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        base = f"/androidpublisher/v3/applications/{play.PACKAGE}/edits"
        Store.seen.append((self.command, self.path, self.headers["Authorization"]))
        if self.path == base:
            Store.pending = copy.deepcopy(Store.tracks)
            return self.answer(200, {"id": "e1"})
        if self.path == f"/upload{base}/e1/bundles?uploadType=media":
            assert body == b"pacote"
            return self.answer(200, {"versionCode": Store.code})
        if self.path == f"{base}/e1:commit":
            if Store.refuse:
                return self.answer(403, {"error": {"message": Store.refuse}})
            releases = [r for t in Store.pending.values() for r in t]
            if Store.draft_app and any(r["status"] != "draft" for r in releases):
                return self.answer(400, {"error": {"message": "Only releases with status draft may be created on draft app."}})
            Store.tracks = Store.pending
            return self.answer(200, {"id": "e1"})
        if self.path == f"{base}/e1" and self.command == "DELETE":
            self.send_response(204)
            return self.end_headers()
        track = self.path.removeprefix(f"{base}/e1/tracks/")
        if self.command == "PUT":
            Store.pending[track] = json.loads(body)["releases"]
        return self.answer(200, {"track": track, "releases": Store.pending.get(track, [])})

    do_GET = do_POST = do_PUT = do_DELETE = handle_call


def release(code, status="completed", **more):
    return {"versionCodes": [str(code)], "status": status, **more}


class PlayTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = HTTPServer(("127.0.0.1", 0), Store)
        threading.Thread(target=cls.server.serve_forever, daemon=True).start()
        play.HOST = f"http://127.0.0.1:{cls.server.server_port}"
        os.environ["PLAY_TOKEN"] = "teste"
        os.environ["NO_PROXY"] = os.environ["no_proxy"] = "127.0.0.1"

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()

    def setUp(self):
        Store.tracks, Store.code, Store.draft_app, Store.refuse, Store.seen = {}, 22, False, None, []

    def fails(self, text, action, *args):
        before = copy.deepcopy(Store.tracks)
        with self.assertRaisesRegex(play.PlayError, text):
            action(*args)
        self.assertEqual(before, Store.tracks)
        self.assertEqual("DELETE", Store.seen[-1][0])

    def test_sends_to_internal_only(self):
        Store.tracks = {"internal": [release(16)], "production": [release(16)]}
        play.send(b"pacote")
        sent = Store.tracks["internal"]
        self.assertEqual([["22"], "completed"], [sent[0]["versionCodes"], sent[0]["status"]])
        self.assertEqual("pt-BR", sent[0]["releaseNotes"][0]["language"])
        self.assertEqual([release(16)], Store.tracks["production"])
        self.assertTrue(all(auth == "Bearer teste" for _, _, auth in Store.seen))

    def test_app_never_published_gets_a_draft(self):
        Store.draft_app = True
        self.assertIn("rascunho", play.send(b"pacote"))
        self.assertEqual("draft", Store.tracks["internal"][0]["status"])

    def test_older_version_does_not_replace_newer(self):
        Store.tracks = {"internal": [release(30)]}
        self.fails("já tem a versão 30", play.send, b"pacote")

    def test_store_refusal_is_shown(self):
        Store.refuse = "The caller does not have permission"
        self.fails("403: The caller", play.send, b"pacote")

    def test_first_release_goes_to_everyone(self):
        Store.tracks = {"internal": [release(22)]}
        self.fails("escolha 100", play.publish, "10")
        play.publish("100")
        self.assertEqual("completed", Store.tracks["production"][0]["status"])

    def test_partial_release_keeps_the_previous_one_then_grows(self):
        Store.tracks = {"internal": [release(22)], "production": [release(16)]}
        play.publish("10")
        new, old = Store.tracks["production"]
        self.assertEqual((0.1, "inProgress", release(16)), (new["userFraction"], new["status"], old))
        play.publish("50")
        self.assertEqual(2, len(Store.tracks["production"]))
        self.assertEqual(0.5, Store.tracks["production"][0]["userFraction"])
        play.publish("pausar")
        self.assertEqual("halted", Store.tracks["production"][0]["status"])
        self.assertEqual(release(16), Store.tracks["production"][1])
        play.publish("100")
        self.assertEqual(1, len(Store.tracks["production"]))
        self.assertNotIn("userFraction", Store.tracks["production"][0])
        self.fails("já está em produção", play.publish, "100")

    def test_draft_and_missing_rollout(self):
        Store.tracks = {"internal": [release(22, "draft")], "production": [release(16)]}
        self.fails("Nenhuma versão", play.publish, "100")
        self.fails("parcial", play.publish, "pausar")

    def test_notes_fit_the_store(self):
        self.assertTrue(play.release_notes())


if __name__ == "__main__":
    unittest.main()
