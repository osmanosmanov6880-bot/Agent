#!/usr/bin/env python3
"""Private, owner-operated Codex runner. Bind loopback; expose only via authenticated HTTPS."""
import base64
import io
import zipfile
import hashlib
import hmac
import json
import os
import pathlib
import re
import secrets
import shutil
import subprocess
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ROOT = pathlib.Path(os.environ.get("OSMANX_ENGINE_ROOT", "~/.osmanx-engine")).expanduser().resolve()
TOKEN = os.environ.get("OSMANX_ENGINE_TOKEN", "")
ID = re.compile(r"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
LOCK = threading.RLock()
JOBS = {}

def environment():
    return {k:v for k,v in os.environ.items() if k not in ("OPENAI_API_KEY","CODEX_API_KEY","OSMANX_ENGINE_TOKEN")}

def login_ok():
    try:
        p = subprocess.run(["codex","login","status"], capture_output=True, text=True, timeout=10, env=environment())
        return p.returncode == 0 and "chatgpt" in (p.stdout+p.stderr).lower()
    except (OSError,subprocess.TimeoutExpired):
        return False

def atomic():
    tmp = ROOT / "jobs.tmp"
    tmp.write_text(json.dumps(JOBS, ensure_ascii=False), encoding="utf-8")
    os.chmod(tmp, 0o600)
    tmp.replace(ROOT / "jobs.json")

def initialize():
    ROOT.mkdir(mode=0o700, parents=True, exist_ok=True)
    (ROOT/"work").mkdir(mode=0o700, exist_ok=True)
    if (ROOT/"jobs.json").exists():
        JOBS.update(json.loads((ROOT/"jobs.json").read_text(encoding="utf-8")))
    for j in JOBS.values():
        if j["status"] == "running":
            j.update(status="failed",error="Исполнитель перезапущен во время работы; проверь файлы вручную.")
    atomic()

def public(j):
    out={k:v for k,v in j.items() if k != "prompt"}
    out["title"]=(j.get("prompt","").splitlines() or ["Проект"])[0][:100].removeprefix("Задача: ").strip()
    work=ROOT/"work"/j["id"]
    def exists(name):
        p=work/name
        return not work.is_symlink() and not p.is_symlink() and p.is_file()
    out["brief_exists"]=exists("OSMANX_BRIEF.md")
    out["report_exists"]=exists("TEST_REPORT.md")
    return out

def list_jobs():
    with LOCK:
        records=[]
        all_jobs=list(JOBS.values())
        for j in reversed(all_jobs[-200:]):
            p=public(j)
            p.pop("result",None)
            p.pop("error",None)
            records.append(p)
        return {"jobs":records,"metrics":{"total":len(all_jobs),"active":sum(j["status"] in ("queued","running","waiting") for j in all_jobs),"completed":sum(j["status"]=="completed" for j in all_jobs),"iterations":sum(j["completed"] for j in all_jobs)}}

def export_job(i):
    with LOCK:
        j=JOBS[i]
        if j["status"] not in ("completed","failed","stopped"):
            raise ValueError("Job still active")
        report=j.get("result","")
        err=j.get("error","")
    work=ROOT/"work"/i
    if not work.is_dir() or work.is_symlink():
        raise ValueError("No project workspace")
    sink=io.BytesIO()
    count=0
    total=0
    excluded={".git","node_modules","__pycache__",".venv","venv",".cache",".codex",".ssh"}
    with zipfile.ZipFile(sink,"w",compression=zipfile.ZIP_DEFLATED,compresslevel=6) as z:
        z.writestr("OSMANX_EXECUTION_REPORT.txt",report+"\n"+err)
        for root,dirs,names in os.walk(work,followlinks=False):
            dirs[:]=[d for d in dirs if d not in excluded and not d.startswith(".") and not (pathlib.Path(root)/d).is_symlink()]
            for name in names:
                p=pathlib.Path(root)/name
                lower=name.lower()
                if name.startswith(".") or p.is_symlink() or not p.is_file() or lower.endswith((".pem",".key",".p12",".pfx",".keystore",".jks")) or lower in ("auth.json","credentials.json","secrets.json") or lower.startswith("id_rsa"):
                    continue
                with p.open("rb") as f:
                    data=f.read(2_000_001)
                total+=len(data);count+=1
                if len(data)>2_000_000 or total>20_000_000 or count>500:
                    raise ValueError("Archive exceeds export limits")
                z.writestr("project/"+p.relative_to(work).as_posix(),data)
    raw=sink.getvalue()
    if len(raw)>5_000_000:
        raise ValueError("Archive exceeds 5 MB")
    return {"id":i,"zip":base64.b64encode(raw).decode("ascii")}

def create(data):
    if not isinstance(data,dict): raise ValueError("JSON object required")
    i,p,n,m=data.get("id"),data.get("prompt"),data.get("rounds"),data.get("interval")
    if not isinstance(i,str) or not ID.fullmatch(i) or not isinstance(p,str) or not p.strip() or len(p)>30000 or type(n) is not int or not 1<=n<=24 or type(m) is not int or not 10<=m<=1440:
        raise ValueError("Invalid job")
    with LOCK:
        if i in JOBS:
            j=JOBS[i]
            if (j["prompt"],j["rounds"],j["interval"])!=(p,n,m): raise ValueError("Conflicting job ID")
            return public(j)
        if sum(j["status"] in ("queued","running","waiting") for j in JOBS.values())>=10: raise ValueError("Queue full")
        JOBS[i]=dict(id=i,prompt=p,rounds=n,interval=m,completed=0,status="queued",due=time.time(),result="",error="",stop_requested=False)
        atomic()
        return public(JOBS[i])

def stop_job(i):
    with LOCK:
        j=JOBS[i]
        if j["status"] in ("queued","waiting","running"):
            j["stop_requested"]=True
            if j["status"]!="running":j["status"]="stopped"
            atomic()
        return public(j)

def pick():
    with LOCK:
        ready=[j for j in JOBS.values() if j["status"] in ("queued","waiting") and j["due"]<=time.time() and not j["stop_requested"]]
        if not ready:return None
        j=min(ready,key=lambda x:x["due"])
        j["status"]="running";atomic()
        return dict(j)

def execute(j):
    workspace=ROOT/"work"/j["id"]
    workspace.mkdir(mode=0o700, exist_ok=True)
    # Last message is outside the agent's workspace so generated project files cannot spoof it.
    output=ROOT/(j["id"]+".last.txt")
    output.unlink(missing_ok=True)
    if not login_ok(): raise RuntimeError("Codex не авторизован через ChatGPT. Выполни codex login на сервере.")
    prompt=("Работай только в выделенной рабочей папке. Не публикуй результаты, не отправляй сообщения, "
            "не используй платные сторонние ресурсы без согласия. Проверяй фактические файлы и тесты. "
            "Не выдавай неподтвержденные результаты за готовые. Верни отчет на русском. "
            "Итерация "+str(j["completed"]+1)+" из "+str(j["rounds"])+".\n"
            "На последующих итерациях продолжай с файлов текущей папки, не начинай заново.\n"
            "Для сайтов и приложений применяй OSMANX Signature: самостоятельно составь и сохрани рабочий промт OSMANX_BRIEF.md, выбери индивидуальную художественную концепцию, функциональную изюминку с пользой для клиента, полноценную навигацию, мобильную адаптацию, доступность и прямую премиальную типографику. Не используй одинаковые шаблоны; проверь реальную сборку и интерфейс, перечисли тесты и ограничения, сохрани фактические команды и результаты в TEST_REPORT.md. В отчёте объясни изюминку и укажи путь к промту и результату. Если нет инструментов, не утверждай, что тесты прошли.\n\n"+j["prompt"])
    # Shell=False and workspace-write; do not use --dangerously-bypass-approvals-and-sandbox.
    args=["codex","exec","--skip-git-repo-check","--sandbox","workspace-write","--output-last-message",str(output),"-"]
    with open(os.devnull,"wb") as sink:
        process=subprocess.run(args,input=prompt,text=True,cwd=workspace,stdout=sink,stderr=sink,timeout=1800,env=environment())
    if process.returncode:raise RuntimeError("Codex завершился с кодом "+str(process.returncode)+". Проверь авторизацию, лимиты и доступность CLI.")
    if not output.is_file():raise RuntimeError("Codex не сохранил итоговый ответ.")
    with output.open(encoding="utf-8",errors="replace") as f:result=f.read(24000)
    output.unlink(missing_ok=True)
    if not result.strip():raise RuntimeError("Пустой ответ Codex.")
    return result

def finish(i,result="",error=""):
    with LOCK:
        j=JOBS[i]
        if error:j.update(status="failed",error=error)
        else:
            j["completed"]+=1;j["result"]=result;j["error"]=""
            j["status"]="stopped" if j["stop_requested"] else "completed" if j["completed"]>=j["rounds"] else "waiting"
            j["due"]=time.time()+j["interval"]*60
        atomic()

def worker():
    while True:
        j=pick()
        if not j:time.sleep(2);continue
        try:finish(j["id"],result=execute(j))
        except Exception as e:finish(j["id"],error=str(e)[:1000])

class Handler(BaseHTTPRequestHandler):
    def log_message(self,*args):pass
    def respond(self,status,data):
        body=json.dumps(data,ensure_ascii=False).encode()
        self.send_response(status);self.send_header("Content-Type","application/json; charset=utf-8")
        self.send_header("Cache-Control","no-store");self.send_header("Content-Length",str(len(body)));self.end_headers();self.wfile.write(body)
    def auth(self):
        return bool(TOKEN) and hmac.compare_digest(self.headers.get("Authorization","").encode(),("Bearer "+TOKEN).encode())
    def do_GET(self):
        if not self.auth():return self.respond(401,{"error":"Unauthorized"})
        if self.path=="/v1/health":return self.respond(200,{"chatgpt_login":login_ok()})
        if self.path=="/v1/jobs":return self.respond(200,list_jobs())
        exp=re.fullmatch(r"/v1/jobs/("+ID.pattern+r")/export",self.path)
        if exp:
            try:return self.respond(200,export_job(exp[1]))
            except KeyError:return self.respond(404,{"error":"Job not found"})
            except (ValueError,OSError):return self.respond(400,{"error":"Archive unavailable or exceeds limits"})
        m=re.fullmatch(r"/v1/jobs/("+ID.pattern+r")",self.path)
        if not m:return self.respond(404,{"error":"Not found"})
        with LOCK:j=public(JOBS[m[1]]) if m[1] in JOBS else None
        self.respond(200 if j else 404,j or {"error":"Job not found"})
    def do_POST(self):
        if not self.auth():return self.respond(401,{"error":"Unauthorized"})
        try:
            n=int(self.headers.get("Content-Length","0"))
            if not 0<n<=150000:return self.respond(413,{"error":"Invalid size"})
            data=json.loads(self.rfile.read(n))
            if self.path=="/v1/jobs":
                if not login_ok():return self.respond(503,{"error":"Codex not signed in to ChatGPT"})
                return self.respond(201,create(data))
            m=re.fullmatch(r"/v1/jobs/("+ID.pattern+r")/stop",self.path)
            if m:return self.respond(200,stop_job(m[1]))
            self.respond(404,{"error":"Not found"})
        except KeyError:self.respond(404,{"error":"Job not found"})
        except (ValueError,TypeError):self.respond(400,{"error":"Invalid request"})

if __name__=="__main__":
    os.umask(0o077)
    if len(TOKEN)<32:raise SystemExit("Set OSMANX_ENGINE_TOKEN to a random secret (32+ characters).")
    if hasattr(os,"geteuid") and os.geteuid()==0:raise SystemExit("Run as a dedicated unprivileged user, not root.")
    initialize()
    threading.Thread(target=worker,daemon=True).start()
    ThreadingHTTPServer(("127.0.0.1",8765),Handler).serve_forever()
