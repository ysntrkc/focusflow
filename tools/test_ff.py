import json
import os
import signal
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
FF_PATH = TOOLS_DIR / "ff.py"


class StubState:
    def __init__(self):
        self.lock = threading.Lock()
        self.requests = []
        self.status_by_path = {}
        self.redirect_to = None

    def record(self, method, path, headers, body):
        with self.lock:
            self.requests.append(
                {
                    "method": method,
                    "path": path,
                    "authorization": headers.get("Authorization"),
                    "body": body,
                }
            )


def start_stub_server():
    state = StubState()

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, format, *args):
            pass

        def _handle(self, method):
            length = int(self.headers.get("Content-Length") or 0)
            raw = self.rfile.read(length) if length > 0 else b""
            body = json.loads(raw.decode("utf-8")) if raw else None
            state.record(method, self.path, self.headers, body)

            if state.redirect_to is not None:
                self.send_response(302)
                self.send_header("Location", state.redirect_to)
                self.end_headers()
                return

            code = state.status_by_path.get((method, self.path))
            if code is None:
                code = state.status_by_path.get((method, "*"))
            if code is None:
                code = 204 if self.path.endswith("/heartbeat") else 200

            if code == 204:
                self.send_response(204)
                self.end_headers()
                return

            payload = json.dumps({"ok": code < 400, "status": code}).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(payload)))
            self.end_headers()
            self.wfile.write(payload)

        def do_PUT(self):
            self._handle("PUT")

        def do_POST(self):
            self._handle("POST")

        def do_GET(self):
            self._handle("GET")

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    return server, state, f"http://localhost:{server.server_port}"


def unused_local_url():
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    return f"http://localhost:{port}"


class FocusFlowCliTest(unittest.TestCase):
    def setUp(self):
        self.server, self.state, self.url = start_stub_server()

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()

    def run_ff(self, args, env_overrides=None, timeout=15):
        env = os.environ.copy()
        env["FOCUSFLOW_URL"] = self.url
        env["FOCUSFLOW_TOKEN"] = "ff_pat_test_secret"
        if env_overrides:
            for key, value in env_overrides.items():
                if value is None:
                    env.pop(key, None)
                else:
                    env[key] = value
        return subprocess.run(
            [sys.executable, str(FF_PATH), *args],
            env=env,
            capture_output=True,
            text=True,
            timeout=timeout,
        )

    def test_should_wrap_succeeding_child_strip_token_and_upload_metrics(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            metrics_path = Path(tmpdir) / "metrics.json"
            token_check_path = Path(tmpdir) / "child_env.txt"
            child_script = (
                "import json, os, pathlib; "
                f"pathlib.Path({str(token_check_path)!r}).write_text(os.environ.get('FOCUSFLOW_TOKEN', 'ABSENT')); "
                f"pathlib.Path({str(metrics_path)!r}).write_text(json.dumps({{'val_ssim': 0.71, 'epoch': 50}}))"
            )
            result = self.run_ff(
                [
                    "run",
                    "--name",
                    "train-model",
                    "--project",
                    "Tez",
                    "--metrics-file",
                    str(metrics_path),
                    "--",
                    sys.executable,
                    "-c",
                    child_script,
                ]
            )
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertEqual(token_check_path.read_text(), "ABSENT")

        puts = [r for r in self.state.requests if r["method"] == "PUT"]
        self.assertEqual(len(puts), 2)
        self.assertEqual(puts[0]["authorization"], "Bearer ff_pat_test_secret")
        self.assertEqual(puts[0]["body"]["status"], "RUNNING")
        self.assertEqual(puts[0]["body"]["name"], "train-model")
        self.assertEqual(puts[0]["body"]["project"], "Tez")
        self.assertEqual(puts[1]["path"], puts[0]["path"])
        self.assertEqual(puts[1]["body"]["status"], "SUCCEEDED")
        self.assertEqual(puts[1]["body"]["metrics"], {"val_ssim": 0.71, "epoch": 50})

    def test_should_wrap_failing_child_and_report_failed_with_child_exit_code(self):
        result = self.run_ff(
            ["run", "--name", "oom-run", "--", sys.executable, "-c", "import sys; sys.exit(7)"]
        )
        self.assertEqual(result.returncode, 7)
        puts = [r for r in self.state.requests if r["method"] == "PUT"]
        self.assertEqual(puts[-1]["body"]["status"], "FAILED")

    def test_should_forward_sigterm_to_child_and_exit_128_plus_signal(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            ready_file = Path(tmpdir) / "ready"
            child_script = (
                "import pathlib, time; "
                f"pathlib.Path({str(ready_file)!r}).write_text('ready'); "
                "time.sleep(30)"
            )
            env = os.environ.copy()
            env["FOCUSFLOW_URL"] = self.url
            env["FOCUSFLOW_TOKEN"] = "ff_pat_test_secret"
            proc = subprocess.Popen(
                [
                    sys.executable,
                    str(FF_PATH),
                    "run",
                    "--name",
                    "signal-run",
                    "--",
                    sys.executable,
                    "-c",
                    child_script,
                ],
                env=env,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=True,
            )
            try:
                deadline = time.monotonic() + 5.0
                while not ready_file.exists() and time.monotonic() < deadline:
                    time.sleep(0.02)
                self.assertTrue(ready_file.exists(), "child never became ready")

                proc.send_signal(signal.SIGTERM)
                _, stderr = proc.communicate(timeout=10)
                self.assertEqual(proc.returncode, 128 + signal.SIGTERM, stderr)
            finally:
                if proc.poll() is None:
                    proc.kill()
                    proc.communicate(timeout=5)

        puts = [r for r in self.state.requests if r["method"] == "PUT"]
        self.assertGreaterEqual(len(puts), 1)
        self.assertEqual(puts[-1]["body"]["status"], "FAILED")

    def test_should_run_child_once_when_server_is_dead_and_warn_on_stderr(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            counter_file = Path(tmpdir) / "ran.txt"
            child_script = (
                "import pathlib; "
                f"p = pathlib.Path({str(counter_file)!r}); "
                "p.write_text((p.read_text() if p.exists() else '') + 'x')"
            )
            dead_url = unused_local_url()
            result = self.run_ff(
                ["run", "--name", "offline-run", "--", sys.executable, "-c", child_script],
                env_overrides={
                    "FOCUSFLOW_URL": dead_url,
                    "FOCUSFLOW_RETRY_DELAY": "0.05",
                },
            )
            self.assertEqual(result.returncode, 0)
            self.assertEqual(counter_file.read_text(), "x")
            self.assertIn("warning", result.stderr.lower())

    def test_should_warn_and_finish_without_metrics_when_metrics_file_is_malformed_or_missing(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            bad_metrics = Path(tmpdir) / "bad.json"
            bad_metrics.write_text("{not valid json")
            result = self.run_ff(
                [
                    "run",
                    "--name",
                    "bad-metrics-run",
                    "--metrics-file",
                    str(bad_metrics),
                    "--",
                    sys.executable,
                    "-c",
                    "pass",
                ]
            )
            self.assertEqual(result.returncode, 0)
            self.assertIn("metrics", result.stderr.lower())

        puts = [r for r in self.state.requests if r["method"] == "PUT"]
        self.assertEqual(puts[-1]["body"]["status"], "SUCCEEDED")
        self.assertNotIn("metrics", puts[-1]["body"])

    def test_should_send_heartbeats_while_child_runs(self):
        result = self.run_ff(
            [
                "run",
                "--name",
                "hb-run",
                "--heartbeat-seconds",
                "0.15",
                "--",
                sys.executable,
                "-c",
                "import time; time.sleep(0.45)",
            ]
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        heartbeats = [
            r for r in self.state.requests if r["method"] == "POST" and r["path"].endswith("/heartbeat")
        ]
        self.assertGreaterEqual(len(heartbeats), 1)

    def test_should_require_https_except_localhost_and_never_follow_redirects(self):
        non_tls = self.run_ff(
            ["words", "--project", "Tez", "1000"],
            env_overrides={"FOCUSFLOW_URL": "http://focusflow.example"},
        )
        self.assertNotEqual(non_tls.returncode, 0)
        self.assertIn("https", non_tls.stderr.lower())

        # Redirect must fail and never follow to a second server.
        target_server, target_state, target_url = start_stub_server()
        try:
            self.state.redirect_to = f"{target_url}/stolen"
            redirected = self.run_ff(
                ["words", "--project", "Tez", "1000"],
                env_overrides={"FOCUSFLOW_RETRY_DELAY": "0.01"},
            )
            self.assertNotEqual(redirected.returncode, 0)
            self.assertEqual(len(target_state.requests), 0)
        finally:
            target_server.shutdown()
            target_server.server_close()

    def test_should_support_manual_run_start_metrics_finish_and_words_and_exit_nonzero_on_failure(self):
        start_res = self.run_ff(["run", "start", "--name", "manual-exp", "--project", "Tez"])
        self.assertEqual(start_res.returncode, 0, start_res.stderr)
        run_id = start_res.stdout.strip()
        self.assertEqual(len(run_id), 36)

        metrics_res = self.run_ff(["run", "metrics", run_id, "--metric", "val_ssim=0.72", "--metric", "tag=v1"])
        self.assertEqual(metrics_res.returncode, 0, metrics_res.stderr)

        finish_res = self.run_ff(["run", "finish", run_id, "--status", "SUCCEEDED", "--note", "done"])
        self.assertEqual(finish_res.returncode, 0, finish_res.stderr)

        words_res = self.run_ff(["words", "--project", "Tez", "12400", "--source", "texcount"])
        self.assertEqual(words_res.returncode, 0, words_res.stderr)

        puts = [r for r in self.state.requests if r["method"] == "PUT"]
        self.assertEqual(len(puts), 3)
        self.assertEqual(puts[0]["body"]["status"], "RUNNING")
        self.assertEqual(puts[1]["body"]["metrics"], {"val_ssim": 0.72, "tag": "v1"})
        self.assertNotIn("status", puts[1]["body"])
        self.assertEqual(puts[2]["body"]["status"], "SUCCEEDED")
        self.assertEqual(puts[2]["body"]["note"], "done")

        posts = [r for r in self.state.requests if r["method"] == "POST" and r["path"] == "/api/v1/ingest/word-counts"]
        self.assertEqual(len(posts), 1)
        self.assertEqual(posts[0]["body"], {"project": "Tez", "words": 12400, "source": "texcount"})

        # Non-zero exit on server error for manual subcommands.
        self.state.status_by_path[("POST", "/api/v1/ingest/word-counts")] = 422
        fail_words = self.run_ff(["words", "--project", "Missing", "100"])
        self.assertNotEqual(fail_words.returncode, 0)


if __name__ == "__main__":
    unittest.main()
