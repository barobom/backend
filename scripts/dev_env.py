#!/usr/bin/env python3
"""Create a private local development configuration without printing credential values."""
import os
from pathlib import Path
import secrets

root = Path(__file__).resolve().parents[1]
target = root / ".env"
if target.exists():
    print("기존 .env를 유지합니다.")
else:
    values = [
        "DATABASE_URL=jdbc:mysql://localhost:53306/barobom?connectionTimeZone=UTC",
        "DATABASE_USERNAME=barobom",
        "DATABASE_PASSWORD=" + secrets.token_urlsafe(36),
        "LOCAL_MYSQL_PORT=53306",
        "MYSQL_ROOT_PASSWORD=" + secrets.token_urlsafe(36),
    ]
    descriptor = os.open(target, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    with os.fdopen(descriptor, "w") as output:
        output.write("\n".join(values) + "\n")
    print("로컬 .env를 생성했습니다. 인증 값은 출력하지 않습니다.")
