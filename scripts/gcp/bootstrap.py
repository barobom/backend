#!/usr/bin/env python3
"""Idempotent development infrastructure bootstrap. Resource IDs and secrets are never written to stdout."""
import argparse,base64,json,secrets,subprocess,time,urllib.request,urllib.error

parser=argparse.ArgumentParser();parser.add_argument('--project',required=True);parser.add_argument('--account',required=True)
parser.add_argument('--region',default='asia-northeast3');parser.add_argument('--repo',default='barobom/backend');parser.add_argument('--skip-database',action='store_true')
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

cloud('배포 API 활성화','services','enable','run.googleapis.com','artifactregistry.googleapis.com','sqladmin.googleapis.com','secretmanager.googleapis.com','iam.googleapis.com','iamcredentials.googleapis.com','sts.googleapis.com','cloudresourcemanager.googleapis.com')
info=cloud('','projects','describe',project);number=str(info['projectNumber'])
repo=json.loads(gh('저장소 확인','api','repos/'+args.repo));repo_id=str(repo['id']);owner_id=str(repo['owner']['id'])
ensure('이미지 저장소 생성',['artifacts','repositories','describe','barobom','--location='+region],['artifacts','repositories','create','barobom','--repository-format=docker','--location='+region])
runtime='barobom-runtime@'+project+'.iam.gserviceaccount.com';deployer='barobom-deployer@'+project+'.iam.gserviceaccount.com'
for short in ['barobom-runtime','barobom-deployer']:
 ensure('실행/배포 계정 생성',['iam','service-accounts','describe',short+'@'+project+'.iam.gserviceaccount.com'],['iam','service-accounts','create',short])
cloud('실행 계정 DB 연결 권한','projects','add-iam-policy-binding',project,'--member=serviceAccount:'+runtime,'--role=roles/cloudsql.client')
cloud('배포 계정 Run 권한','projects','add-iam-policy-binding',project,'--member=serviceAccount:'+deployer,'--role=roles/run.developer')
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
secret('barobom-database-url','jdbc:postgresql:///barobom?cloudSqlInstance='+project+':'+region+':barobom-postgres&socketFactory=com.google.cloud.sql.postgres.SocketFactory&cloudSqlRefreshStrategy=lazy')
password=secret('barobom-database-password')

if not args.skip_database:
 instance=cloud('','sql','instances','describe','barobom-postgres',optional=True)
 if instance is None:
  cloud('소규모 개발 DB 생성 요청','sql','instances','create','barobom-postgres','--database-version=POSTGRES_17','--edition=ENTERPRISE','--tier=db-f1-micro','--region='+region,'--storage-size=10','--storage-type=SSD','--no-storage-auto-increase','--backup-start-time=18:00','--retained-backups-count=3','--availability-type=zonal','--deletion-protection','--async')
  instance=cloud('','sql','instances','describe','barobom-postgres')
 if instance.get('state')!='RUNNABLE':raise RuntimeError('Database is still provisioning; rerun after it becomes RUNNABLE')
 databases=cloud('','sql','databases','list','--instance=barobom-postgres')
 if not any(db.get('name')=='barobom' for db in databases):cloud('앱 DB 생성','sql','databases','create','barobom','--instance=barobom-postgres')
 users=cloud('','sql','users','list','--instance=barobom-postgres')
 if not any(user.get('name')=='barobom_app' for user in users):
  api('POST','https://sqladmin.googleapis.com/sql/v1beta4/projects/'+project+'/instances/barobom-postgres/users',{'name':'barobom_app','password':password,'type':'BUILT_IN'})
  print('DB 사용자 생성 요청 완료 (비밀번호는 Secret Manager에서만 읽음)',flush=True)

gh('환경 생성','api','--method','PUT','repos/'+args.repo+'/environments/development')
for name,value in {'GCP_PROJECT_ID':project,'GCP_REGION':region,'GCP_RUNTIME_SERVICE_ACCOUNT':runtime,'GCP_DEPLOY_SERVICE_ACCOUNT':deployer,'GCP_WIF_PROVIDER':'projects/'+number+'/locations/global/workloadIdentityPools/github/providers/github'}.items():
 gh('환경 설정','secret','set',name,'--repo',args.repo,'--env','development',input=value)
print('GitHub development 환경에 키 없는 배포 설정 저장 완료; 값은 출력하지 않음',flush=True)
