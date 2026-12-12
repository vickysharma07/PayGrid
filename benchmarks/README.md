# Load test

Run from the `paygrid` folder (PowerShell). It spends fictional money from NOVA-1001.

```powershell
docker compose -f docker-compose.yml -f benchmarks/docker-compose.load.yml up --build -d
docker run --rm -i -e PLATFORM_URL=http://host.docker.internal:8080 -e BANK_URL=http://host.docker.internal:8101 -e VUS=10 -e ITERATIONS=500 -v "${PWD}/benchmarks:/scripts" grafana/k6 run /scripts/load.js
docker compose up -d     # restore the normal limits
```

Record your machine (CPU, RAM), VUS, ITERATIONS, `http_reqs` per second, `http_req_duration` percentiles,
`http_req_failed` and whether all checks passed. Start small and raise the load in steps.
This script has not been run by its author; no results are claimed.
