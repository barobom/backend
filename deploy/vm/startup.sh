#!/usr/bin/env bash
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get install -y -qq ca-certificates curl python3
install -m 0755 -d /etc/apt/keyrings
curl -fsSL https://download.docker.com/linux/debian/gpg -o /etc/apt/keyrings/docker.asc
chmod a+r /etc/apt/keyrings/docker.asc
echo 'deb [arch=amd64 signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/debian bookworm stable' > /etc/apt/sources.list.d/docker.list
apt-get update -qq
apt-get install -y -qq docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
systemctl enable --now docker
install -d -m 0700 /opt/barobom/private
python3 - <<'PY'
import base64,json,os,time,urllib.request
from pathlib import Path
def metadata(path):
 request=urllib.request.Request('http://metadata.google.internal/computeMetadata/v1/'+path,headers={'Metadata-Flavor':'Google'})
 with urllib.request.urlopen(request,timeout=15) as response:return response.read().decode()
project=metadata('project/project-id');domain=metadata('instance/attributes/barobom-domain')
token=json.loads(metadata('instance/service-accounts/default/token'))['access_token']
def secret(name):
 for attempt in range(30):
  try:
   req=urllib.request.Request('https://secretmanager.googleapis.com/v1/projects/'+project+'/secrets/'+name+'/versions/1:access',headers={'Authorization':'Bearer '+token})
   with urllib.request.urlopen(req,timeout=20) as response:return base64.b64decode(json.load(response)['payload']['data']).decode()
  except Exception:
   if attempt==29:raise RuntimeError('Secret access failed; raw details omitted') from None
   time.sleep(2)
path=Path('/opt/barobom/private/runtime.env')
if not path.exists():
 values={'DATABASE_PASSWORD':secret('barobom-database-password'),'MYSQL_ROOT_PASSWORD':secret('barobom-mysql-root-password'),'JWT_SECRET_BASE64':secret('barobom-jwt-key'),'APP_DOMAIN':domain,'CORS_ALLOWED_ORIGINS':'http://localhost:3000,http://localhost:5173'}
 descriptor=os.open(path,os.O_CREAT|os.O_EXCL|os.O_WRONLY,0o600)
 with os.fdopen(descriptor,'w') as out:out.write(''.join(k+'='+v+'\n' for k,v in values.items()))
Path('/opt/barobom/private/ready').touch()
print('Barobom VM bootstrap ready; secret values omitted')
PY
