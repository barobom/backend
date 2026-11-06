#!/usr/bin/env python3
"""Root-only VM release activation; secret environment and command output are never printed."""
from pathlib import Path
import argparse,json,os,re,shutil,subprocess,tempfile,time,urllib.request

parser=argparse.ArgumentParser();parser.add_argument('--image',required=True);args=parser.parse_args()
if os.geteuid()!=0:raise SystemExit('Root required')
root=Path('/opt/barobom');private=root/'private';environment=private/'runtime.env'
if not (private/'ready').exists():raise SystemExit('VM bootstrap is not ready')
def metadata(path):
 req=urllib.request.Request('http://metadata.google.internal/computeMetadata/v1/'+path,headers={'Metadata-Flavor':'Google'})
 with urllib.request.urlopen(req,timeout=15) as response:return response.read().decode()
project=metadata('project/project-id')
if not re.fullmatch(r'asia-northeast3-docker\.pkg\.dev/'+re.escape(project)+r'/barobom/backend@sha256:[a-f0-9]{64}',args.image):raise SystemExit('Image repository or digest invalid')
def execute(label,cmd,env=None,input=None):
 result=subprocess.run(cmd,cwd=root,env=env,input=input,capture_output=True,text=True,timeout=600)
 if result.returncode:raise RuntimeError(label+' failed; raw output omitted')
 print(label+' completed',flush=True);return result.stdout
old=environment.read_text();new=re.sub(r'^APP_IMAGE=.*\n?','',old,flags=re.MULTILINE)+'APP_IMAGE='+args.image+'\n'
source=Path(__file__).resolve().parent
for name in ['compose.yml','Caddyfile']:shutil.copyfile(source/name,root/name)
compose=['docker','compose','--env-file',str(environment),'-f',str(root/'compose.yml')]
with tempfile.TemporaryDirectory(prefix='barobom-docker-',dir=private) as config:
 token=json.loads(metadata('instance/service-accounts/default/token'))['access_token'];env={**os.environ,'DOCKER_CONFIG':config}
 execute('Registry login',['docker','login','-u','oauth2accesstoken','--password-stdin','asia-northeast3-docker.pkg.dev'],env=env,input=token)
 environment.write_text(new);environment.chmod(0o600)
 try:
  execute('Compose validation',compose+['config','--quiet'],env=env)
  execute('Image pull',compose+['pull'],env=env)
  execute('Start services',compose+['up','--detach','--remove-orphans'],env=env)
  for attempt in range(90):
   try:
    with urllib.request.urlopen('http://127.0.0.1:18080/actuator/health/readiness',timeout=5) as response:
     if response.status==200 and json.load(response).get('status')=='UP':break
   except Exception:pass
   time.sleep(2)
  else:raise RuntimeError('Application readiness timed out')
 except Exception:
  if 'APP_IMAGE=' in old:
   environment.write_text(old);execute('Restore previous application image',compose+['up','--detach','--no-deps','app'],env=env)
  raise
 print('VM application readiness UP; database connection verified',flush=True)
