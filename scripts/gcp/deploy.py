#!/usr/bin/env python3
"""Deploy a tested JAR by immutable image digest without printing internal identifiers or credentials."""
from pathlib import Path
import argparse,json,os,subprocess,tempfile,urllib.request,time

p=argparse.ArgumentParser();p.add_argument('--account');p.add_argument('--public',action='store_true',help='Owner-only initial public endpoint setup')
a=p.parse_args();project=os.environ['GCP_PROJECT_ID'];region=os.environ.get('GCP_REGION','asia-northeast3');runtime=os.environ['GCP_RUNTIME_SERVICE_ACCOUNT']
root=Path(__file__).resolve().parents[2];sha=subprocess.run(['git','rev-parse','HEAD'],capture_output=True,text=True,check=True,cwd=root).stdout.strip()
image=region+'-docker.pkg.dev/'+project+'/barobom/backend:'+sha
account=['--account='+a.account] if a.account else []
def run(label,cmd,env=None,input=None):
 r=subprocess.run(cmd,cwd=root,env=env,input=input,capture_output=True,text=True,timeout=900)
 if r.returncode:raise RuntimeError(label+' failed; command output omitted to protect deployment identifiers')
 print(label+' 완료',flush=True);return r.stdout

def cloud(label,*cmd):return run(label,['gcloud',*cmd,'--project='+project,'--quiet','--format=json',*account])
with tempfile.TemporaryDirectory(prefix='barobom-docker-') as config:
 token=run('단기 레지스트리 인증',['gcloud','auth','print-access-token',*account]).strip()
 env={**os.environ,'DOCKER_CONFIG':config}
 run('이미지 저장소 로그인',['docker','login','--username','oauth2accesstoken','--password-stdin',region+'-docker.pkg.dev'],env=env,input=token)
 run('컨테이너 빌드·등록',['docker','buildx','build','--platform','linux/amd64','--tag',image,'--push','.'],env=env)
result=json.loads(cloud('이미지 digest 확인','artifacts','docker','images','describe',image))
digest=result['image_summary']['digest'];reference=image.rsplit(':',1)[0]+'@'+digest
flags=['run','deploy','barobom-api','--image='+reference,'--region='+region,'--service-account='+runtime,'--port=8080','--cpu=1','--memory=768Mi','--min=0','--max=1','--concurrency=20','--timeout=60','--execution-environment=gen2','--set-env-vars=^|^SPRING_PROFILES_ACTIVE=prod|DATABASE_USERNAME=barobom_app|CORS_ALLOWED_ORIGINS=http://localhost:3000,http://localhost:5173','--set-secrets=DATABASE_URL=barobom-database-url:1,DATABASE_PASSWORD=barobom-database-password:1,JWT_SECRET_BASE64=barobom-jwt-key:1','--startup-probe=httpGet.path=/actuator/health/readiness,httpGet.port=8080,initialDelaySeconds=0,periodSeconds=5,timeoutSeconds=5,failureThreshold=48','--liveness-probe=httpGet.path=/actuator/health/liveness,httpGet.port=8080,periodSeconds=30,timeoutSeconds=5,failureThreshold=3','--labels=app=barobom,commit='+sha]
if a.public:flags.append('--allow-unauthenticated')
service=json.loads(cloud('Cloud Run 리비전 배포',*flags));url=service['status']['url']
ready=service.get('status',{}).get('latestReadyRevisionName');created=service.get('status',{}).get('latestCreatedRevisionName')
if not ready or ready!=created:raise RuntimeError('New revision is not ready')
checks=0
for path in ['/actuator/health/readiness','/api/v1/system/info','/v3/api-docs','/swagger-ui/index.html']:
 with urllib.request.urlopen(url+path,timeout=60) as response:
  if response.status!=200:raise RuntimeError('HTTPS smoke failed at '+path)
 checks+=1;print('HTTPS 검사 통과 '+path,flush=True)
out=root/'.local/deploy-result.json';out.parent.mkdir(exist_ok=True)
out.write_text(json.dumps({'commit':sha,'digest':digest,'https_checks':checks,'ready':True,'url':url},indent=2)+'\n')
print('배포 검증 완료; HTTPS 검사='+str(checks)+'개; readiness=UP',flush=True)
