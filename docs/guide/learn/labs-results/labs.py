"""cc42ffe 학습 실습. 전용 clone/8075/lens_lab에서만 사용한다. 비밀값은 출력하지 않는다."""
import collections, http.cookiejar, json, os, pathlib, signal, subprocess, time, urllib.request, urllib.error
BASE='http://127.0.0.1:8075'
KEY=os.environ['LENS_RUNNER_KEY']
ROOT=pathlib.Path.cwd()
assert os.environ.get('LENS_LAB_ROOT') == str(ROOT.resolve()), '전용 clone에서 LENS_LAB_ROOT를 설정해'
def emit(lab, **result): print(json.dumps({'lab':lab, **result},ensure_ascii=False),flush=True)
class Visitor:
    def __init__(self):
        self.jar=http.cookiejar.CookieJar(); self.opener=urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))
    def call(self,method,path,body=None,headers=None):
        h={} if headers is None else dict(headers)
        data=None if body is None else json.dumps(body).encode()
        if body is not None: h['Content-Type']='application/json'
        try: r=self.opener.open(urllib.request.Request(BASE+path,data=data,headers=h,method=method),timeout=15)
        except urllib.error.HTTPError as e: r=e
        raw=r.read(); parsed=json.loads(raw) if raw else None
        return r.status,parsed,dict(r.headers)
    def change(self,path,body=None,extra=None):
        self.call('GET','/api/demo/csrf')
        csrf=next(c.value for c in self.jar if c.name=='XSRF-TOKEN')
        return self.call('POST',path,body,{'Origin':BASE,'X-XSRF-TOKEN':csrf,**(extra or {})})
def internal(path,body=None):
    return Visitor().call('POST','/api/internal'+path,body,{'X-Lens-Runner-Key':KEY})
def create(v,fault='none'):
    status,data,_=v.change('/api/runs',{'fault':fault,'fixtureRevision':1,'idempotencyKey':str(time.time_ns())})
    assert status==202,(status,data)
    return data['runId']
def counts(run): return dict(collections.Counter(c['verdict'] for c in run['cells']))
def start_worker():
    log=open(ROOT/'worker-lab.log','a')
    proc=subprocess.Popen(['node','runner/src/worker.ts'],env={**os.environ,'LENS_BASE_URL':BASE,'LENS_BROWSER_CHANNEL':os.environ.get('LENS_BROWSER_CHANNEL','chrome')},stdout=log,stderr=log,start_new_session=True)
    return proc,log
def stop_worker(p,log):
    if p.poll() is None: os.killpg(p.pid,signal.SIGKILL); p.wait(timeout=15)
    log.close()
visitors=[Visitor() for _ in range(6)]
rate=[v.change('/api/demo/session',extra={'X-Real-IP':f'203.0.113.{i+1}'})[0] for i,v in enumerate(visitors)]
assert rate==[200]*5+[429],rate
v=visitors[0]
reuse=v.change('/api/demo/session')[0]
emit('rate',statuses=rate,reuse=reuse,spoofed_header_ignored=True)
no_origin=v.call('POST','/api/demo/session')[0]
no_csrf=v.call('POST','/api/demo/session',headers={'Origin':BASE})[0]
wrong_origin=v.change('/api/demo/session',extra={'Origin':'https://evil.test'})[0]
emit('csrf',no_origin=no_origin,no_csrf=no_csrf,wrong_origin=wrong_origin,valid=v.change('/api/demo/session')[0])
# Direct HTTP observations use run-scoped cell authentication, not the original fixture account.
for fault in ['none','hidden-leak']:
    rid=create(v,fault); st,claim,_=internal('/claim'); assert st==200
    target=next(c for c in claim['cells'] if c['cellId']=='basic-expired')
    cell=Visitor(); st,_,_=cell.call('POST','/api/internal/bootstrap',{'token':target['token']},{'X-Lens-Runner-Key':KEY}); assert st==200
    st,service,_=cell.call('GET','/api/service')
    emit('leak',fault=fault,status=st,service=service)
    replay=internal('/bootstrap',{'token':target['token']})[0]
    emit('token',fault=fault,replay_status=replay)
    assert internal(f'/runs/{rid}/finish',{'attemptId':claim['attemptId'],'oracleRevision':'manual-lab'})[0]==200
# Actual worker termination after at least one cell has been recorded.
rid=create(v); proc,log=start_worker(); t0=time.monotonic()
try:
    while True:
        _,run,_=v.call('GET',f'/api/runs/{rid}')
        if counts(run).get('match',0)>=2: break
        if proc.poll() is not None or time.monotonic()-t0>50: raise RuntimeError('worker did not produce two matches')
        time.sleep(.3)
    before=counts(run); stop_worker(proc,log); stopped=time.monotonic()
    while True:
        _,run,_=v.call('GET',f'/api/runs/{rid}')
        if run['status'] not in ['queued','running']: break
        if time.monotonic()-stopped>110: raise RuntimeError('stale recovery timed out')
        time.sleep(1)
    emit('kill',before=before,after=counts(run),status=run['status'],seconds_after_stop=round(time.monotonic()-stopped,1))
finally:
    if proc.poll() is None: stop_worker(proc,log)
proc,log=start_worker()
try:
    for fault in ['none','hidden-leak','visible-leak','false-lock']:
        p=subprocess.run(['node','cli/policy-check.ts','--base-url',BASE,'--fault',fault,'--json'],capture_output=True,text=True,timeout=125)
        if p.stdout:
            data=json.loads(p.stdout)
            emit('cli',fault=fault,exit=p.returncode,counts=dict(collections.Counter(c['verdict'] for c in data['cells'])),differences=[{'cellId':c['cellId'],'differences':c['differences']} for c in data['cells'] if c['differences']])
        else: emit('cli',fault=fault,exit=p.returncode,error=p.stderr.strip())
    # No unknown port: stop only this worker and use a short CLI timeout on a queued run.
    stop_worker(proc,log)
    p=subprocess.run(['node','cli/policy-check.ts','--base-url',BASE,'--fault','none','--timeout','1'],capture_output=True,text=True,timeout=15)
    emit('cli-no-worker',exit=p.returncode,error=p.stderr.strip())
finally:
    if proc.poll() is None: stop_worker(proc,log)
