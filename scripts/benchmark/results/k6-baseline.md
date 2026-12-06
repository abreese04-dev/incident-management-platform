Scenario: mixed, 1 VUs, 30s. Total 2425 requests, 79.2 req/s, error rate 0.00%

| endpoint | requests | p50 ms | p95 ms | p99 ms | max ms |
|---|---|---|---|---|---|
| list | 265 | 38.3 | 49.6 | 58.3 | 281.5 |
| search | 139 | 42.0 | 122.5 | 146.2 | 266.7 |
| filter | 137 | 59.9 | 75.2 | 84.9 | 101.4 |
| detail | 169 | 7.8 | 12.0 | 19.2 | 20.6 |
| analytics | 27 | 6.8 | 75.6 | 293.1 | 364.2 |
| create | 843 | 16.1 | 22.5 | 31.9 | 279.7 |
| comment | 843 | 16.1 | 24.6 | 35.2 | 255.0 |
