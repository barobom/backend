#!/usr/bin/env python3
"""Run Gradle against a disposable MySQL database and print redacted output to the console only."""
from pathlib import Path
from datetime import datetime
from zoneinfo import ZoneInfo
import base64,subprocess,os,secrets,sys,time,re,xml.etree.ElementTree as ET

root=Path(__file__).resolve().parents[1]
run=sys.argv[1]
password=secrets.token_urlsafe(32)
jwt_secret=base64.b64encode(secrets.token_bytes(48)).decode()
container='barobom-test-'+secrets.token_hex(5)
redactions=[password,jwt_secret,container,str(root)]
def clean(text):
    for value in redactions:text=text.replace(value,'[생략]')
    text=re.sub(r'jdbc:mysql://[^\s,;]+','[격리 MySQL JDBC 주소]',text)
    return text
def log(kind,message):
    line=datetime.now(ZoneInfo('Asia/Seoul')).isoformat(timespec='seconds')+' ['+run+'] '+kind+' '+clean(str(message))
    print(line,flush=True)
revision=subprocess.run(['git','rev-parse','HEAD'],cwd=root,capture_output=True,text=True,check=True).stdout.strip()
# Windows는 셸 스크립트 gradlew를 직접 실행할 수 없으므로 gradlew.bat을 사용한다. Mac/Linux는 기존 ./gradlew를 그대로 쓴다.
gradle=str(root/'gradlew.bat') if os.name=='nt' else './gradlew'
log('계획','목적=실제 MySQL 기반 빌드·통합 검증; 위치=로컬 Docker/Java 17; 명령='+('gradlew.bat' if os.name=='nt' else './gradlew')+' clean build --no-daemon; 기준=모든 테스트 통과, 마이그레이션 성공, DB 컨테이너 종료')
log('환경','소스='+revision+'; MySQL 8.4; 임시 DB 1개; 실제 사용자 정보=0건')
started=time.monotonic();created=False;exit_code=1;cleanup=False
try:
    env={**os.environ,'MYSQL_PASSWORD':password,'MYSQL_ROOT_PASSWORD':secrets.token_urlsafe(36)}
    command=['docker','run','--detach','--rm','--name',container,'--publish','127.0.0.1::3306','--env','MYSQL_PASSWORD','--env','MYSQL_ROOT_PASSWORD','--env','MYSQL_USER=barobom_test','--env','MYSQL_DATABASE=barobom','mysql:8.4']
    result=subprocess.run(command,env=env,capture_output=True,text=True,timeout=180)
    if result.returncode:raise RuntimeError('테스트 DB 생성 실패: '+clean(result.stderr[-1000:]))
    created=True;log('준비','격리 MySQL 컨테이너 시작')
    for attempt in range(60):
        ready=subprocess.run(['docker','exec','--env','MYSQL_PWD',container,'mysql','--host=127.0.0.1','--user=barobom_test','--database=barobom','--execute=SELECT 1'],env={**os.environ,'MYSQL_PWD':password},capture_output=True,text=True)
        if ready.returncode==0:break
        time.sleep(1)
    else:raise RuntimeError('DB 준비 제한 시간 초과')
    mapping=subprocess.run(['docker','port',container,'3306'],capture_output=True,text=True,check=True).stdout.strip()
    port=mapping.rsplit(':',1)[1]
    env.update({'TEST_DATABASE_URL':'jdbc:mysql://127.0.0.1:'+port+'/barobom?connectionTimeZone=UTC','TEST_DATABASE_USERNAME':'barobom_test','TEST_DATABASE_PASSWORD':password,'TEST_JWT_SECRET_BASE64':jwt_secret})
    log('준비','DB 접속 준비 완료; 임시 비밀번호는 환경 변수로만 전달')
    # Gradle 출력은 UTF-8이다. Windows 기본 코드 페이지(cp949)로 읽으면 한글에서 중단되므로 명시하고, 깨진 바이트는 대체 문자로 남긴다.
    p=subprocess.Popen([gradle,'clean','build','--no-daemon'],cwd=root,env=env,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,encoding='utf-8',errors='replace',bufsize=1)
    for line in p.stdout:
        log('Gradle',line.rstrip())
    exit_code=p.wait()
except Exception as error:
    log('실행 오류',str(error));exit_code=1
finally:
    if created:
        stopped=subprocess.run(['docker','stop',container],capture_output=True,text=True,timeout=30)
        cleanup=stopped.returncode==0
    else:cleanup=True
    tests=failures=errors=skipped=0
    for f in (root/'build/test-results/test').glob('TEST-*.xml'):
        suite=ET.parse(f).getroot()
        tests+=int(suite.get('tests','0'));failures+=int(suite.get('failures','0'));errors+=int(suite.get('errors','0'));skipped+=int(suite.get('skipped','0'))
    log('결과',f'테스트={tests}, 실패={failures}, 오류={errors}, 생략={skipped}, 종료 코드={exit_code}, 소요={time.monotonic()-started:.2f}초')
    log('정리','테스트 DB 종료 '+('완료' if cleanup else '미완료'))
    if exit_code or failures or errors or tests == 0 or not cleanup:sys.exit(1)
