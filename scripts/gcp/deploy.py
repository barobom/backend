#!/usr/bin/env python3
"""Publish an immutable image and activate it on the development VM through IAP/OS Login."""
from pathlib import Path
import argparse,json,os,shlex,shutil,subprocess,tempfile,time,urllib.request

p=argparse.ArgumentParser();p.add_argument('--account');a=p.parse_args()
project=os.environ['GCP_PROJECT_ID'];region=os.environ.get('GCP_REGION','asia-northeast3')
zone=os.environ['GCP_ZONE'];vm=os.environ['GCP_VM_NAME'];url=os.environ['GCP_API_BASE_URL']
root=Path(__file__).resolve().parents[2];sha=subprocess.run(['git','rev-parse','HEAD'],capture_output=True,text=True,check=True,cwd=root).stdout.strip()
image=region+'-docker.pkg.dev/'+project+'/barobom/backend:'+sha
account=['--account='+a.account] if a.account else []
def run(label,cmd,env=None,input=None,optional=False):
 r=subprocess.run(cmd,cwd=root,env=env,input=input,capture_output=True,text=True,timeout=900)
 if r.returncode:
  if optional:return None
  raise RuntimeError(label+' failed (exit='+str(r.returncode)+'); raw output omitted')
 if label:print(label+' completed',flush=True)
 return r.stdout

def cloud(label,*cmd,optional=False):return run(label,['gcloud',*cmd,'--project='+project,'--quiet','--format=json',*account],optional=optional)
original=Path(os.environ.get('DOCKER_CONFIG',str(Path.home()/'.docker')))
host=run('',['docker','context','inspect','--format={{.Endpoints.docker.Host}}']).strip()
with tempfile.TemporaryDirectory(prefix='barobom-docker-') as config:
 plugins=original/'cli-plugins'
 if plugins.is_dir():shutil.copytree(plugins,Path(config)/'cli-plugins',symlinks=True)
 token=run('Short-lived registry authentication',['gcloud','auth','print-access-token',*account]).strip()
 env={**os.environ,'DOCKER_CONFIG':config,'DOCKER_HOST':host}
 run('Registry login',['docker','login','--username','oauth2accesstoken','--password-stdin',region+'-docker.pkg.dev'],env=env,input=token)
 run('Build and publish image',['docker','buildx','build','--platform','linux/amd64','--tag',image,'--push','.'],env=env)
result=json.loads(cloud('Resolve image digest','artifacts','docker','images','describe',image))
digest=result['image_summary']['digest'];reference=image.rsplit(':',1)[0]+'@'+digest
ssh=['compute','ssh',vm,'--zone='+zone,'--tunnel-through-iap','--ssh-key-expire-after=10m']
for attempt in range(30):
 if cloud('',*ssh,'--command=sudo test -f /opt/barobom/private/ready',optional=True) is not None:break
 print('Waiting for VM startup/IAP readiness; attempt='+str(attempt+1),flush=True);time.sleep(5)
else:raise RuntimeError('VM bootstrap/IAP readiness timeout')
target='/tmp/barobom-release-'+sha[:12]
cloud('Prepare release directory',*ssh,'--command=mkdir -p '+shlex.quote(target))
cloud('Transfer reviewed deployment files','compute','scp','--recurse','--zone='+zone,'--tunnel-through-iap','deploy/vm',vm+':'+target+'/')
cloud('Activate VM application',*ssh,'--command=sudo python3 '+shlex.quote(target+'/vm/activate.py')+' --image '+shlex.quote(reference))
checks=0
for path in ['/actuator/health/readiness','/api/v1/system/info','/v3/api-docs','/swagger-ui/index.html']:
 for attempt in range(30):
  try:
   with urllib.request.urlopen(url+path,timeout=15) as response:
    if response.status!=200:raise RuntimeError('Unexpected HTTP status')
    if path.endswith('/readiness') and json.load(response).get('status')!='UP':raise RuntimeError('Database readiness is not UP')
   break
  except Exception:
   if attempt==29:raise RuntimeError('HTTPS verification failed at '+path) from None
   time.sleep(3)
 checks+=1;print('HTTPS passed '+path,flush=True)
out=root/'.local/deploy-result.json';out.parent.mkdir(exist_ok=True)
out.write_text(json.dumps({'commit':sha,'digest':digest,'https_checks':checks,'ready':True,'url':url,'target':'Compute Engine VM'},indent=2)+'\n')
print('Deployment verified; HTTPS checks='+str(checks),flush=True)
