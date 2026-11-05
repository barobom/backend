#!/usr/bin/env python3
"""Exercise the production image with a disposable database; never record container environment or raw logs."""
from pathlib import Path
from datetime import datetime
from zoneinfo import ZoneInfo
import base64,json,os,secrets,subprocess,sys,time,urllib.request,urllib.error

run=sys.argv[1]; image=sys.argv[2]
root=Path(__file__).resolve().parents[1];out=root/'.local/test-results'/run;out.mkdir(parents=True,exist_ok=False)
logfile=(out/'execution.log').open('x')
def log(message):
 line=datetime.now(ZoneInfo('Asia/Seoul')).isoformat(timespec='seconds')+' ['+run+'] '+message
 print(line,flush=True);logfile.write(line+'\n');logfile.flush()
def docker(*args,env=None):
 r=subprocess.run(['docker',*args],env=env,capture_output=True,text=True,timeout=120)
 if r.returncode:raise RuntimeError('Docker command failed: '+args[0]+' (raw output omitted)')
 return r.stdout.strip()
name='barobom-smoke-'+secrets.token_hex(5);net=name+'-net';db=name+'-db';app=name+'-app'
password=secrets.token_urlsafe(36);key=base64.b64encode(secrets.token_bytes(48)).decode()
created=[];checks=0;passed=False;cleanup=True;started=time.monotonic()
log('계획 목적=운영 이미지 HTTP/비루트 실행 검증; 위치=로컬 또는 CI Docker; 명령=python3 scripts/container_smoke.py RUN IMAGE; 기준=7개 검사 통과 및 모든 임시 자원 정리')
try:
 docker('network','create',net);created.append(('network',net))
 docker('run','-d','--name',db,'--network',net,'--env','MYSQL_PASSWORD','--env','MYSQL_ROOT_PASSWORD','--env','MYSQL_USER=barobom_test','--env','MYSQL_DATABASE=barobom','mysql:8.4',env={**os.environ,'MYSQL_PASSWORD':password,'MYSQL_ROOT_PASSWORD':secrets.token_urlsafe(36)});created.append(('container',db))
 for _ in range(60):
  r=subprocess.run(['docker','exec','--env','MYSQL_PWD',db,'mysql','--host=127.0.0.1','--user=barobom_test','--database=barobom','--execute=SELECT 1'],env={**os.environ,'MYSQL_PWD':password},capture_output=True)
  if r.returncode==0:break
  time.sleep(1)
 else:raise RuntimeError('Database readiness timeout')
 env={**os.environ,'DATABASE_URL':'jdbc:mysql://'+db+':3306/barobom?connectionTimeZone=UTC','DATABASE_USERNAME':'barobom_test','DATABASE_PASSWORD':password,'JWT_SECRET_BASE64':key}
 docker('run','-d','--name',app,'--network',net,'-p','127.0.0.1::8080','--env','DATABASE_URL','--env','DATABASE_USERNAME','--env','DATABASE_PASSWORD','--env','JWT_SECRET_BASE64',image,env=env);created.append(('container',app))
 port=docker('port',app,'8080').rsplit(':',1)[1];base='http://127.0.0.1:'+port
 def request(path):
  try:
   with urllib.request.urlopen(base+path,timeout=10) as response:return response.status,response.read()
  except urllib.error.HTTPError as response:return response.code,response.read()
 for _ in range(90):
  try:
   status,body=request('/actuator/health/readiness')
   if status==200 and json.loads(body).get('status')=='UP':break
  except (OSError,ValueError):pass
  time.sleep(1)
 else:raise RuntimeError('Application readiness timeout; raw logs omitted to protect configuration')
 for path,status in [('/actuator/health/readiness',200),('/actuator/health/liveness',200),('/api/v1/system/info',200),('/api/v1/auth/me',401),('/v3/api-docs',200),('/swagger-ui/index.html',200)]:
  actual,_=request(path)
  if actual!=status:raise RuntimeError(path+' expected='+str(status)+' actual='+str(actual))
  checks+=1;log('통과 HTTP '+path+' status='+str(status))
 user=docker('inspect','--format={{.Config.User}}',app)
 if user!='10001:10001':raise RuntimeError('Container must use non-root uid/gid')
 checks+=1;log('통과 실행 UID:GID=10001:10001');passed=True
except Exception as error:log('실행 오류 '+str(error))
finally:
 for kind,resource in reversed(created):
  r=subprocess.run(['docker','rm','-f',resource] if kind=='container' else ['docker','network','rm',resource],capture_output=True)
  cleanup=cleanup and r.returncode==0
 summary={'run':run,'checks':checks,'passed':passed,'cleanup_success':cleanup,'elapsed_seconds':round(time.monotonic()-started,2)}
 (out/'summary.json').write_text(json.dumps(summary,ensure_ascii=False,indent=2)+'\n');log('결과 '+json.dumps(summary,ensure_ascii=False));logfile.close()
 if not passed or not cleanup:sys.exit(1)
