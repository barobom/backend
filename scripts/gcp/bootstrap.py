#!/usr/bin/env python3
"""Idempotent development infrastructure bootstrap. Resource IDs and secrets are never written to stdout."""
from pathlib import Path
import argparse,base64,json,secrets,subprocess,time,urllib.request,urllib.error

parser=argparse.ArgumentParser();parser.add_argument('--project',required=True);parser.add_argument('--account',required=True)
parser.add_argument('--region',default='asia-northeast3');parser.add_argument('--repo',default='barobom/backend');parser.add_argument('--zone',default='asia-northeast3-a')
args=parser.parse_args();project=args.project;region=args.region

def cloud(label,*command,optional=False):
 r=subprocess.run(['gcloud',*command,'--project='+project,'--account='+args.account,'--quiet','--format=json'],capture_output=True,text=True,timeout=240)
 if r.returncode:
  if optional:return None
  raise RuntimeError(label+' failed; raw output omitted (inspect locally with authenticated gcloud)')
 if label:print(label+' 완료',flush=True)
 return json.loads(r.stdout) if r.stdout.strip() else {}

def ensure(label,describe,create):
 result=cloud('',*describe,optional=True)
 return result if result is not None else cloud(label,*create)

def gh(label,*command,input=None):
 r=subprocess.run(['gh',*command],input=input,capture_output=True,text=True,timeout=60)
 if r.returncode:raise RuntimeError(label+' failed; raw output omitted')
 return r.stdout

cloud('배포 API 활성화','services','enable','compute.googleapis.com','iap.googleapis.com','oslogin.googleapis.com','artifactregistry.googleapis.com','secretmanager.googleapis.com','iam.googleapis.com','iamcredentials.googleapis.com','sts.googleapis.com','cloudresourcemanager.googleapis.com')
info=cloud('','projects','describe',project);number=str(info['projectNumber'])
repo=json.loads(gh('저장소 확인','api','repos/'+args.repo));repo_id=str(repo['id']);owner_id=str(repo['owner']['id'])
ensure('이미지 저장소 생성',['artifacts','repositories','describe','barobom','--location='+region],['artifacts','repositories','create','barobom','--repository-format=docker','--location='+region])
runtime='barobom-runtime@'+project+'.iam.gserviceaccount.com';deployer='barobom-deployer@'+project+'.iam.gserviceaccount.com'
for short in ['barobom-runtime','barobom-deployer']:
 ensure('실행/배포 계정 생성',['iam','service-accounts','describe',short+'@'+project+'.iam.gserviceaccount.com'],['iam','service-accounts','create',short])
cloud('VM 이미지 읽기 권한','artifacts','repositories','add-iam-policy-binding','barobom','--location='+region,'--member=serviceAccount:'+runtime,'--role=roles/artifactregistry.reader')
for role in ['roles/compute.viewer','roles/compute.osAdminLogin','roles/iap.tunnelResourceAccessor']:
 cloud('배포 계정 IAP·OS Login 권한','projects','add-iam-policy-binding',project,'--member=serviceAccount:'+deployer,'--role='+role)
cloud('이미지 저장소 쓰기 권한','artifacts','repositories','add-iam-policy-binding','barobom','--location='+region,'--member=serviceAccount:'+deployer,'--role=roles/artifactregistry.writer')
cloud('실행 계정 지정 권한','iam','service-accounts','add-iam-policy-binding',runtime,'--member=serviceAccount:'+deployer,'--role=roles/iam.serviceAccountUser')
ensure('OIDC pool 생성',['iam','workload-identity-pools','describe','github','--location=global'],['iam','workload-identity-pools','create','github','--location=global','--display-name=GitHub Actions'])
condition="assertion.repository_id == '"+repo_id+"' && assertion.repository_owner_id == '"+owner_id+"' && (assertion.ref == 'refs/heads/main' || assertion.ref == 'refs/heads/release/dev')"
provider_args=['--location=global','--workload-identity-pool=github','--issuer-uri=https://token.actions.githubusercontent.com','--attribute-mapping=google.subject=assertion.sub,attribute.repository_id=assertion.repository_id,attribute.ref=assertion.ref','--attribute-condition='+condition]
provider=cloud('','iam','workload-identity-pools','providers','describe','github','--location=global','--workload-identity-pool=github',optional=True)
cloud('OIDC 저장소·배포 브랜치 제한','iam','workload-identity-pools','providers','update-oidc' if provider is not None else 'create-oidc','github',*provider_args)
principal='principalSet://iam.googleapis.com/projects/'+number+'/locations/global/workloadIdentityPools/github/attribute.repository_id/'+repo_id
cloud('키 없는 배포 계정 위임','iam','service-accounts','add-iam-policy-binding',deployer,'--member='+principal,'--role=roles/iam.workloadIdentityUser')

access=subprocess.run(['gcloud','auth','print-access-token','--account='+args.account],capture_output=True,text=True,check=True).stdout.strip()
def api(method,url,body=None):
 request=urllib.request.Request(url,data=None if body is None else json.dumps(body).encode(),method=method,headers={'Authorization':'Bearer '+access,'Content-Type':'application/json'})
 try:
  with urllib.request.urlopen(request,timeout=60) as response:return json.load(response)
 except urllib.error.HTTPError as error:raise RuntimeError('Cloud API HTTP '+str(error.code)+'; body omitted') from None

def secret(name,value=None):
 ensure('실행 비밀 설정 생성',['secrets','describe',name],['secrets','create',name,'--replication-policy=automatic'])
 versions=cloud('','secrets','versions','list',name,'--filter=state=ENABLED')
 if not versions:
  if value is None:value=secrets.token_urlsafe(40)
  api('POST','https://secretmanager.googleapis.com/v1/projects/'+project+'/secrets/'+name+':addVersion',{'payload':{'data':base64.b64encode(value.encode()).decode()}})
 cloud('실행 계정 비밀별 읽기 권한','secrets','add-iam-policy-binding',name,'--member=serviceAccount:'+runtime,'--role=roles/secretmanager.secretAccessor')
 result=api('GET','https://secretmanager.googleapis.com/v1/projects/'+project+'/secrets/'+name+'/versions/latest:access')
 return base64.b64decode(result['payload']['data']).decode()

secret('barobom-jwt-key',base64.b64encode(secrets.token_bytes(48)).decode())
secret('barobom-mysql-root-password')
password=secret('barobom-database-password')

ensure('전용 VPC 생성',['compute','networks','describe','barobom-network'],['compute','networks','create','barobom-network','--subnet-mode=custom'])
ensure('전용 subnet 생성',['compute','networks','subnets','describe','barobom-subnet','--region='+region],['compute','networks','subnets','create','barobom-subnet','--network=barobom-network','--range=10.53.0.0/24','--region='+region])
for name,ports,sources,tags in [('barobom-web','tcp:80,tcp:443','0.0.0.0/0','barobom-web'),('barobom-iap-ssh','tcp:22','35.235.240.0/20','barobom-ssh')]:
 ensure('방화벽 제한 설정',['compute','firewall-rules','describe',name],['compute','firewall-rules','create',name,'--network=barobom-network','--allow='+ports,'--source-ranges='+sources,'--target-tags='+tags])
ensure('고정 공개 주소 생성',['compute','addresses','describe','barobom-ip','--region='+region],['compute','addresses','create','barobom-ip','--region='+region])
address=cloud('','compute','addresses','describe','barobom-ip','--region='+region)
domain='barobom.'+address['address'].replace('.','-')+'.sslip.io'
startup=Path(__file__).resolve().parents[2]/'deploy/vm/startup.sh'
ensure('소형 개발 VM 생성',['compute','instances','describe','barobom-dev','--zone='+args.zone],['compute','instances','create','barobom-dev','--zone='+args.zone,'--machine-type=e2-small','--image-family=debian-12','--image-project=debian-cloud','--boot-disk-size=20GB','--boot-disk-type=pd-balanced','--network=barobom-network','--subnet=barobom-subnet','--address='+address['address'],'--tags=barobom-web,barobom-ssh','--service-account='+runtime,'--scopes=cloud-platform','--metadata=enable-oslogin=TRUE,block-project-ssh-keys=TRUE,barobom-domain='+domain,'--metadata-from-file=startup-script='+str(startup),'--shielded-secure-boot','--deletion-protection'])
# Remove privileges that belonged only to the unused managed runtime.
cloud('','projects','remove-iam-policy-binding',project,'--member=serviceAccount:'+runtime,'--role=roles/cloudsql.client',optional=True)
cloud('','projects','remove-iam-policy-binding',project,'--member=serviceAccount:'+deployer,'--role=roles/run.developer',optional=True)

gh('환경 생성','api','--method','PUT','repos/'+args.repo+'/environments/development')
for name,value in {'GCP_PROJECT_ID':project,'GCP_REGION':region,'GCP_ZONE':args.zone,'GCP_VM_NAME':'barobom-dev','GCP_API_BASE_URL':'https://'+domain,'GCP_RUNTIME_SERVICE_ACCOUNT':runtime,'GCP_DEPLOY_SERVICE_ACCOUNT':deployer,'GCP_WIF_PROVIDER':'projects/'+number+'/locations/global/workloadIdentityPools/github/providers/github'}.items():
 gh('환경 설정','secret','set',name,'--repo',args.repo,'--env','development',input=value)
print('GitHub development 환경에 키 없는 배포 설정 저장 완료; 값은 출력하지 않음',flush=True)
