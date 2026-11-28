import pathlib,tempfile,unittest,uuid
from unittest.mock import patch
import server

class QueueTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory()
        server.ROOT=pathlib.Path(self.tmp.name)
        server.JOBS.clear()
        server.initialize()
        self.id=str(uuid.uuid4())
        self.data=dict(id=self.id,prompt="Create index.html",rounds=2,interval=10)
    def tearDown(self):self.tmp.cleanup()
    def test_progress_and_stop(self):
        self.assertEqual(server.create(self.data)["status"],"queued")
        self.assertNotIn("prompt",server.create(self.data))
        self.assertEqual(server.pick()["status"],"running")
        self.assertIsNone(server.pick())
        server.finish(self.id,"actual response")
        self.assertEqual(server.JOBS[self.id]["completed"],1)
        self.assertEqual(server.JOBS[self.id]["status"],"waiting")
        self.assertIsNone(server.pick())
        self.assertEqual(server.stop_job(self.id)["status"],"stopped")
    def test_invalid_and_failure(self):
        with self.assertRaises(ValueError):server.create(dict(self.data,interval=0))
        server.create(self.data);server.pick()
        with self.assertRaises(ValueError):server.create(dict(self.data,prompt="different"))
        server.finish(self.id,error="CLI failed")
        self.assertEqual(server.JOBS[self.id]["status"],"failed")
        self.assertEqual(server.JOBS[self.id]["completed"],0)
    def test_restart_does_not_invent_completion(self):
        server.create(self.data);server.pick();server.JOBS.clear();server.initialize()
        self.assertEqual(server.JOBS[self.id]["status"],"failed")
    def test_real_cli_required(self):
        with patch.object(server,"login_ok",return_value=False):
            with self.assertRaises(RuntimeError):server.execute(self.data)
    def test_second_round(self):
        server.create(self.data);server.pick();server.finish(self.id,"one")
        server.JOBS[self.id]["due"]=0
        server.pick();server.finish(self.id,"two")
        self.assertEqual(server.JOBS[self.id]["completed"],2)
        self.assertEqual(server.JOBS[self.id]["status"],"completed")
    def test_archive_and_history(self):
        import io,base64,zipfile
        server.create(self.data);server.pick()
        work=server.ROOT/"work"/self.id;work.mkdir()
        (work/"index.html").write_text("actual")
        (work/"OSMANX_BRIEF.md").write_text("brief")
        (work/"TEST_REPORT.md").write_text("not a pass claim")
        (work/".env").write_text("secret")
        with self.assertRaises(ValueError):server.export_job(self.id)
        server.finish(self.id,"done")
        server.stop_job(self.id)
        rec=server.list_jobs()["jobs"][0]
        self.assertTrue(rec["brief_exists"])
        self.assertTrue(rec["report_exists"])
        self.assertNotIn("prompt",rec)
        self.assertNotIn("result",rec)
        with zipfile.ZipFile(io.BytesIO(base64.b64decode(server.export_job(self.id)["zip"]))) as z:
            self.assertEqual(z.read("project/index.html"),b"actual")
            self.assertNotIn("project/.env",z.namelist())
    def test_http_auth_and_job_history(self):
        import json,threading,urllib.request,urllib.error
        token="t"*32
        with patch.object(server,"TOKEN",token),patch.object(server,"login_ok",return_value=True):
            http=server.ThreadingHTTPServer(("127.0.0.1",0),server.Handler)
            t=threading.Thread(target=http.serve_forever,daemon=True);t.start()
            root="http://127.0.0.1:"+str(http.server_port)
            def request(path,data=None,auth=True):
                headers={"Authorization":"Bearer "+token} if auth else {}
                if data is not None:headers["Content-Type"]="application/json"
                req=urllib.request.Request(root+path,headers=headers,data=json.dumps(data).encode() if data is not None else None)
                with urllib.request.urlopen(req,timeout=5) as r:return json.loads(r.read())
            try:
                with self.assertRaises(urllib.error.HTTPError) as e:request("/v1/jobs",auth=False)
                self.assertEqual(e.exception.code,401)
                self.assertTrue(request("/v1/health")["chatgpt_login"])
                self.assertEqual(request("/v1/jobs",self.data)["status"],"queued")
                self.assertEqual(request("/v1/jobs")["metrics"]["total"],1)
                self.assertEqual(request("/v1/jobs/"+self.id)["id"],self.id)
                self.assertEqual(request("/v1/jobs/"+self.id+"/stop",{})["status"],"stopped")
            finally:http.shutdown();http.server_close();t.join(timeout=5)
if __name__=="__main__":unittest.main()
