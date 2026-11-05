# MySQL verification evidence

| Run ID | Tests/checks | Failures | Seconds | Result | Temporary DB cleanup |
|---|---:|---:|---:|---|---|
| [API-CONTRACT-MYSQL-20261105-R1](API-CONTRACT-MYSQL-20261105-R1/execution.log) | 14 | 0 | 30.66 | PASS | True |
| [AUTH-MYSQL-20261105-R1](AUTH-MYSQL-20261105-R1/execution.log) | 12 | 0 | 26.26 | PASS | True |
| [FOUNDATION-MYSQL-20261105-R1](FOUNDATION-MYSQL-20261105-R1/execution.log) | 2 | 0 | 17.45 | PASS | True |
| [MYSQL-20261105-R1](MYSQL-20261105-R1/execution.log) | 12 | 12 | 34.68 | FAIL | True |
| [MYSQL-20261105-R2](MYSQL-20261105-R2/execution.log) | 12 | 0 | 27.06 | PASS | True |
| [MYSQL-CLOUD-CONNECTOR-20261105-R1](MYSQL-CLOUD-CONNECTOR-20261105-R1/execution.log) | 12 | 0 | 27.89 | PASS | True |
| [MYSQL-IMAGE-20261105-R1](MYSQL-IMAGE-20261105-R1/execution.log) | 7 | 0 | 30.68 | PASS | True |

Timestamps use KST (+09:00). See each summary for the executed revision. A test count of 0 after compilation failure is not a successful test run. Earlier database evidence is retained separately as historical evidence. Local integration/image checks do not prove cloud deployment. API-CONTRACT includes 14 tests; MYSQL-IMAGE was built before the API documentation changes.
