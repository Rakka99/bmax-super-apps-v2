#!/usr/bin/env python3
"""Bmax SuperApps - collector snapshot kesehatan operasional (read-only).

Dijalankan di VPS oleh systemd timer / cron setiap 1-2 menit. Menulis SATU baris ke
public.system_health_snapshots memakai service role DARI FILE ENV SERVER.
Tidak mencetak/mengirim kredensial, env container, atau isi log bisnis.

Selain metrik, collector memproses antrean runbook yang sudah diotorisasi Admin:
  * refresh_health / probe_services  (L1, read-only)
  * restart_worker                   (L2, hanya jika TIDAK ada job sync RUNNING)

Jalankan manual:  python3 /opt/bmax-monitor/collector.py
"""

from __future__ import annotations

import fcntl
import json
import os
import re
import shlex
import shutil
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timedelta, timezone

REST_URL = os.environ.get("BMAX_REST_URL", "http://127.0.0.1:8003").rstrip("/")
ENV_FILE = os.environ.get("BMAX_ENV_FILE", "/opt/supabase-project/.env")
COLLECTOR_VERSION = "1.1.1"
PG_CONTAINER = "supabase-db"
WORKER_CONTAINER = "bmax-worker-worker-1"
REDIS_CONTAINER = "bmax-worker-redis-1"
LOCK_FILE = "/var/lock/bmax-monitor-collector.lock"
REQUEST_TIMEOUT = 20
PROBE_TIMEOUT = 4

# Container yang wajib ada untuk aplikasi. Container opsional (Studio/Meta) boleh berhenti
# tanpa memicu alert, tetapi tetap ditampilkan apa adanya di halaman Docker.
CRITICAL_CONTAINERS = {
    "supabase-db",
    "supabase-auth",
    "supabase-rest",
    "realtime-dev.supabase-realtime",
    "supabase-storage",
    "supabase-pooler",
    "supabase-envoy",
    "bmax-worker-worker-1",
    "bmax-worker-redis-1",
}
OPTIONAL_CONTAINERS = {"supabase-studio", "supabase-meta"}

DEFAULT_SETTINGS = {
    "cpu_warn_pct": 85,
    "ram_warn_pct": 85,
    "disk_warn_pct": 80,
    "disk_free_min_pct": 15,
    "snapshot_retention_days": 14,
    "polling_seconds": 120,
    # Swap 512 MB terlalu sensitif untuk host 16 GB: 819 MB (20% dari 4 GB)
    # masih sehat selama RAM tersedia > 5 GB. Alert baru mulai di 1 GB.
    "swap_warn_mb": 1024,
}


def run(cmd: str, timeout: int = 20, stdin: str | None = None) -> str:
    result = subprocess.run(
        cmd, shell=True, capture_output=True, text=True, timeout=timeout, input=stdin
    )
    if result.returncode != 0:
        raise RuntimeError(result.stderr.strip()[:300] or f"exit {result.returncode}")
    return result.stdout.strip()


def psql(sql: str, user: str = "postgres", timeout: int = 20) -> str:
    # SEBELUM: json.dumps(sql) -> shell meneruskan "\n" literal ke psql sehingga query
    # dianggap backslash command ("invalid command \n"). shlex.quote meneruskan newline
    # apa adanya dan tetap aman untuk tanda kutip di dalam SQL.
    command = (
        f"docker exec -i {PG_CONTAINER} psql -U {user} -d postgres "
        f"-At -F '|' -c {shlex.quote(sql)}"
    )
    return run(command, timeout=timeout)


def read_env(path: str) -> dict[str, str]:
    values: dict[str, str] = {}
    if not os.path.exists(path):
        return values
    with open(path, "r", encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            key, value = line.split("=", 1)
            values[key.strip()] = value.strip().strip('"').strip("'")
    return values


def read_meminfo() -> dict[str, int]:
    values: dict[str, int] = {}
    with open("/proc/meminfo", "r", encoding="utf-8") as handle:
        for line in handle:
            if ":" not in line:
                continue
            key, rest = line.split(":", 1)
            m = re.match(r"\s*(\d+)", rest)
            if m:
                values[key] = int(m.group(1))
    return values


def cpu_percent() -> float | None:
    def read() -> tuple[int, int]:
        with open("/proc/stat", "r", encoding="utf-8") as handle:
            fields = handle.readline().split()[1:]
        nums = [int(x) for x in fields]
        idle = nums[3] + (nums[4] if len(nums) > 4 else 0)
        return sum(nums), idle

    try:
        total1, idle1 = read()
        time.sleep(0.35)
        total2, idle2 = read()
        dt = max(1, total2 - total1)
        return round(max(0.0, min(100.0, (1 - (idle2 - idle1) / dt) * 100)), 2)
    except Exception:
        return None


def host_metrics() -> dict:
    mem = read_meminfo()
    load1, load5, load15 = os.getloadavg()
    usage = shutil.disk_usage("/")
    psi = None
    try:
        with open("/proc/pressure/memory", "r", encoding="utf-8") as handle:
            m = re.search(r"some avg10=([\d.]+)", handle.read())
            psi = float(m.group(1)) if m else None
    except Exception:
        pass
    return {
        "cpu_count": os.cpu_count() or 1,
        "cpu_pct": cpu_percent(),
        "load1": round(load1, 2),
        "load5": round(load5, 2),
        "load15": round(load15, 2),
        "mem_total_mb": round(mem.get("MemTotal", 0) / 1024),
        "mem_available_mb": round(mem.get("MemAvailable", 0) / 1024),
        "mem_used_mb": round((mem.get("MemTotal", 0) - mem.get("MemAvailable", 0)) / 1024),
        "swap_total_mb": round(mem.get("SwapTotal", 0) / 1024),
        "swap_used_mb": round(
            (mem.get("SwapTotal", 0) - mem.get("SwapFree", 0)) / 1024
        ),
        "disk_total_gb": round(usage.total / 1024**3, 1),
        "disk_used_gb": round(usage.used / 1024**3, 1),
        "disk_avail_gb": round(usage.free / 1024**3, 1),
        "uptime_seconds": int(float(open("/proc/uptime").read().split()[0])),
        "psi_some_avg10": psi,
    }


def parse_mib(text: str | None) -> float | None:
    if not text:
        return None
    m = re.match(r"([\d.]+)\s*(KiB|MiB|GiB|kB|MB|GB)", text)
    if not m:
        return None
    value = float(m.group(1))
    unit = m.group(2)
    if unit in ("KiB", "kB"):
        return round(value / 1024, 1)
    if unit in ("GiB", "GB"):
        return round(value * 1024, 1)
    return round(value, 1)


def docker_metrics() -> dict:
    names = [n for n in run("docker ps -a --format '{{.Names}}'").splitlines() if n]
    stats: dict[str, dict] = {}
    try:
        for line in run("docker stats --no-stream --format '{{json .}}'", timeout=30).splitlines():
            if not line.strip():
                continue
            row = json.loads(line)
            stats[row.get("Name", "")] = row
    except Exception:
        pass

    by_name: dict[str, dict] = {}
    if names:
        inspected = json.loads(run("docker inspect " + " ".join(names), timeout=30))
        for item in inspected:
            name = str(item.get("Name", "")).lstrip("/")
            state = item.get("State") or {}
            health = (state.get("Health") or {}).get("Status")
            stat = stats.get(name, {})
            critical = name in CRITICAL_CONTAINERS
            optional = name in OPTIONAL_CONTAINERS
            running = state.get("Status") == "running"
            unhealthy = (running and health == "unhealthy") or (
                critical and state.get("Status") != "running"
            )
            by_name[name] = {
                "name": name,
                "state": state.get("Status"),
                "health": health,
                "critical": critical,
                "optional": optional,
                "unhealthy": unhealthy,
                "restarts": int(item.get("RestartCount") or 0),
                "mem_mb": parse_mib((stat.get("MemUsage") or "").split("/")[0].strip()),
                "cpu_pct": (
                    float((stat.get("CPUPerc") or "0%").replace("%", ""))
                    if stat
                    else None
                ),
            }

    containers = sorted(by_name.values(), key=lambda c: c["name"])
    return {
        "total": len(containers),
        "running": sum(1 for c in containers if c["state"] == "running"),
        "unhealthy": sum(1 for c in containers if c["unhealthy"]),
        "critical_total": sum(1 for c in containers if c["critical"]),
        "containers": containers,
    }


def postgres_metrics() -> dict:
    row = psql(
        """
        select version(),
               pg_database_size(current_database()) / 1048576,
               (select setting::int from pg_settings where name = 'max_connections'),
               count(*) filter (where backend_type = 'client backend'),
               count(*) filter (where state = 'active'),
               count(*) filter (where state = 'idle'),
               count(*) filter (where state = 'idle in transaction' and now() - state_change > interval '5 minutes'),
               (select count(*) from pg_locks where not granted),
               (select coalesce(round(sum(blks_hit) * 100.0 / nullif(sum(blks_hit + blks_read), 0), 2), 0) from pg_stat_database),
               count(*) filter (where state = 'active' and now() - query_start > interval '30 seconds'),
               (select coalesce(sum(deadlocks), 0) from pg_stat_database),
               (select coalesce(round(sum(temp_bytes) / 1048576.0, 0), 0) from pg_stat_database),
               (select coalesce(sum(n_dead_tup), 0) from pg_stat_user_tables where relname in ('customers','billings','sync_jobs','pitu_sync_retry_queue')),
               (select coalesce(round(sum(pg_total_relation_size(relid)) / 1048576.0, 0), 0) from pg_stat_user_tables where relname in ('customers','billings','sync_jobs','pitu_sync_retry_queue')),
               (select last_autovacuum from pg_stat_user_tables where relname = 'billings')
        from pg_stat_activity
        """
    ).split("|")
    version = (row[0] if row else "PostgreSQL").split(" on ")[0]
    return {
        "version": version[:80],
        "db_size_mb": int(float(row[1])) if len(row) > 1 and row[1] else None,
        "connections": int(row[3]) if len(row) > 3 and row[3] else None,
        "max_connections": int(row[2]) if len(row) > 2 and row[2] else None,
        "active": int(row[4]) if len(row) > 4 and row[4] else None,
        "idle": int(row[5]) if len(row) > 5 and row[5] else None,
        "long_tx": int(row[6]) if len(row) > 6 and row[6] else 0,
        "locks_waiting": int(row[7]) if len(row) > 7 and row[7] else 0,
        "cache_hit_pct": float(row[8]) if len(row) > 8 and row[8] else None,
        "slow_queries": int(row[9]) if len(row) > 9 and row[9] else 0,
        "deadlocks": int(row[10]) if len(row) > 10 and row[10] else 0,
        "temp_mb": int(float(row[11])) if len(row) > 11 and row[11] else 0,
        "dead_tuples": int(row[12]) if len(row) > 12 and row[12] else 0,
        "key_tables_mb": int(float(row[13])) if len(row) > 13 and row[13] else 0,
        "last_autovacuum": row[14] if len(row) > 14 and row[14] else None,
    }


def worker_metrics() -> dict:
    container_state = run(
        "docker inspect -f '{{.State.Status}}' " + WORKER_CONTAINER
    ) if WORKER_CONTAINER else "missing"
    jobs = psql(
        """
        select count(*) filter (where upper(status) = 'RUNNING'),
               count(*) filter (where upper(status) = 'FAILED' and created_at > now() - interval '24 hours'),
               count(*) filter (where upper(status) = 'RUNNING' and started_at < now() - interval '15 minutes'),
               (select count(*) from pitu_sync_retry_queue where status = 'PENDING'),
               (select count(*) from pitu_sync_retry_queue where status = 'DEAD'),
               (select min(created_at) from pitu_sync_retry_queue where status = 'PENDING'),
               (select max(started_at) from sync_jobs),
               (select max(last_queried_at) from pitu_inquiry_audit),
               (select max(completed_at) from sync_jobs where upper(status) in ('COMPLETED','COMPLETED_WITH_ERRORS'))
        from sync_jobs
        """
    ).split("|")
    oldest = jobs[5] if len(jobs) > 5 and jobs[5] else None
    oldest_age_min = None
    if oldest:
        try:
            oldest_dt = datetime.fromisoformat(oldest.replace("Z", "+00:00"))
            oldest_age_min = max(0, int((datetime.now(timezone.utc) - oldest_dt).total_seconds() // 60))
        except Exception:
            oldest_age_min = None
    try:
        scheduler_jobs = int(psql("select count(*) from cron.job where active", user="supabase_admin"))
    except Exception:
        scheduler_jobs = None
    return {
        "container_state": container_state,
        "sync_running": int(jobs[0]) if jobs and jobs[0] else 0,
        "sync_failed_24h": int(jobs[1]) if len(jobs) > 1 and jobs[1] else 0,
        "sync_stuck": int(jobs[2]) if len(jobs) > 2 and jobs[2] else 0,
        "retry_pending": int(jobs[3]) if len(jobs) > 3 and jobs[3] else 0,
        "retry_dead": int(jobs[4]) if len(jobs) > 4 and jobs[4] else 0,
        "oldest_retry_age_min": oldest_age_min,
        "last_job_at": jobs[6] if len(jobs) > 6 and jobs[6] else None,
        "last_inquiry_at": jobs[7] if len(jobs) > 7 and jobs[7] else None,
        "last_sync_at": jobs[8] if len(jobs) > 8 and jobs[8] else None,
        "scheduler_jobs": scheduler_jobs,
    }


def redis_metrics() -> dict:
    state = run("docker inspect -f '{{.State.Status}}' " + REDIS_CONTAINER)
    info = run(f"docker exec {REDIS_CONTAINER} redis-cli INFO")
    mem = re.search(r"used_memory:(\d+)", info)
    peak = re.search(r"used_memory_peak:(\d+)", info)
    clients = re.search(r"connected_clients:(\d+)", info)
    evicted = re.search(r"evicted_keys:(\d+)", info)
    keys = run(f"docker exec {REDIS_CONTAINER} redis-cli DBSIZE")
    return {
        "state": state,
        "used_memory_mb": round(int(mem.group(1)) / 1048576, 1) if mem else None,
        "peak_memory_mb": round(int(peak.group(1)) / 1048576, 1) if peak else None,
        "connected_clients": int(clients.group(1)) if clients else None,
        "evicted_keys": int(evicted.group(1)) if evicted else None,
        "keys": int(keys) if keys.isdigit() else None,
    }


def http_probe(path: str, service_key: str) -> dict:
    started = time.monotonic()
    request = urllib.request.Request(
        f"{REST_URL}{path}",
        headers={
            "apikey": service_key,
            "Authorization": f"Bearer {service_key}",
            "Accept": "application/json",
        },
    )
    try:
        with urllib.request.urlopen(request, timeout=PROBE_TIMEOUT) as response:
            code = response.status
            body = response.read(160).decode("utf-8", "replace")
    except urllib.error.HTTPError as exc:
        code = exc.code
        body = ""
    except Exception as exc:  # noqa: BLE001
        return {"status": "DOWN", "http_status": None, "latency_ms": None,
                "detail": type(exc).__name__}
    latency = int((time.monotonic() - started) * 1000)
    return {
        "status": "HEALTHY" if 200 <= code < 400 else "DEGRADED",
        "http_status": code,
        "latency_ms": latency,
        "detail": body[:120],
    }


def supabase_metrics(service_key: str) -> dict:
    probes = {
        "Auth": ("/auth/v1/health", True),
        "REST API": ("/rest/v1/", True),
        "Storage": ("/storage/v1/version", True),
    }
    services: list[dict] = []
    for name, (path, critical) in probes.items():
        probe = http_probe(path, service_key)
        services.append({
            "name": name,
            "status": probe["status"],
            "latency_ms": probe["latency_ms"],
            "http_status": probe["http_status"],
            "detail": probe["detail"],
            "critical": critical,
        })

    # Komponen tanpa endpoint HTTP yang layak diprobe tetap dinilai dari health container.
    container_services = {
        "PostgreSQL": "supabase-db",
        "Realtime": "realtime-dev.supabase-realtime",
        "Pooler": "supabase-pooler",
        "Edge Functions": "supabase-edge-functions",
        "API Gateway": "supabase-envoy",
        "Studio": "supabase-studio",
    }
    for name, container in container_services.items():
        try:
            state = run(f"docker inspect -f '{{{{.State.Status}}}}|{{{{if .State.Health}}}}{{{{.State.Health.Status}}}}{{{{end}}}}' {container}")
            status_raw, health = (state.split("|", 1) + [""])[:2]
        except Exception:
            status_raw, health = "missing", ""
        if status_raw == "running":
            label = "HEALTHY" if health in ("", "healthy") else health.upper()
        elif name == "Studio":
            label = "STOPPED"
        else:
            label = "DOWN"
        services.append({
            "name": name,
            "status": label,
            "latency_ms": None,
            "http_status": None,
            "detail": f"container={status_raw}" + (f" health={health}" if health else ""),
            "critical": name not in ("Studio", "Edge Functions"),
        })
    return {"checked_at": datetime.now(timezone.utc).isoformat(), "services": services}


def api_request(service_key: str, method: str, path: str, body: dict | None = None) -> object:
    data = json.dumps(body).encode("utf-8") if body is not None else None
    request = urllib.request.Request(
        f"{REST_URL}{path}",
        data=data,
        method=method,
        headers={
            "apikey": service_key,
            "Authorization": f"Bearer {service_key}",
            "Content-Type": "application/json",
            "Prefer": "return=minimal",
        },
    )
    with urllib.request.urlopen(request, timeout=REQUEST_TIMEOUT) as response:
        raw = response.read()
        return json.loads(raw) if raw else None


def load_settings(service_key: str) -> dict:
    settings = dict(DEFAULT_SETTINGS)
    try:
        rows = api_request(
            service_key, "GET",
            "/rest/v1/admin_monitoring_settings?id=eq.1&select=cpu_warn_pct,ram_warn_pct,"
            "disk_warn_pct,disk_free_min_pct,snapshot_retention_days,polling_seconds",
        )
        if isinstance(rows, list) and rows:
            settings.update({k: v for k, v in rows[0].items() if v is not None})
    except Exception:
        pass
    return settings


def build_alerts(host: dict | None, docker: dict | None, pg: dict | None,
                 worker: dict | None, redis: dict | None, supabase: dict | None,
                 settings: dict) -> list[dict]:
    alerts: list[dict] = []

    if host:
        total = host.get("mem_total_mb") or 0
        avail = host.get("mem_available_mb")
        if total and avail is not None:
            used_pct = (total - avail) * 100 / total
            if used_pct >= 92:
                alerts.append({"level": "CRITICAL", "code": "RAM_CRITICAL",
                               "message": f"RAM terpakai {used_pct:.0f}% - risiko OOM."})
            elif used_pct >= settings["ram_warn_pct"]:
                alerts.append({"level": "WARN", "code": "RAM_HIGH",
                               "message": f"RAM terpakai {used_pct:.0f}%."})
        disk_total = host.get("disk_total_gb") or 0
        disk_used = host.get("disk_used_gb") or 0
        if disk_total:
            disk_pct = disk_used * 100 / disk_total
            if disk_pct >= 90:
                alerts.append({"level": "CRITICAL", "code": "DISK_CRITICAL",
                               "message": f"Disk terpakai {disk_pct:.0f}%."})
            elif disk_pct >= settings["disk_warn_pct"]:
                alerts.append({"level": "WARN", "code": "DISK_HIGH",
                               "message": f"Disk terpakai {disk_pct:.0f}%."})
            if (100 - disk_pct) < settings["disk_free_min_pct"]:
                alerts.append({"level": "WARN", "code": "DISK_FREE_LOW",
                               "message": f"Ruang disk kosong {100 - disk_pct:.0f}%."})
        cores = host.get("cpu_count") or 1
        load = host.get("load1") or 0
        if load / cores >= 2:
            alerts.append({"level": "CRITICAL", "code": "LOAD_CRITICAL",
                           "message": f"Load {load} pada {cores} core."})
        elif load / cores >= 1:
            alerts.append({"level": "WARN", "code": "LOAD_HIGH",
                           "message": f"Load {load} pada {cores} core."})
        swap_warn_mb = int(settings.get("swap_warn_mb", 1024))
        if (host.get("swap_used_mb") or 0) > swap_warn_mb:
            alerts.append({"level": "WARN", "code": "SWAP_USED",
                           "message": f"Swap terpakai {host['swap_used_mb']} MB (ambang {swap_warn_mb} MB)."})

    if pg:
        conn, maxc = pg.get("connections"), pg.get("max_connections")
        if conn and maxc and conn * 100 / maxc >= 85:
            alerts.append({"level": "WARN", "code": "PG_CONNECTIONS_HIGH",
                           "message": f"Koneksi PostgreSQL {conn}/{maxc}."})
        if (pg.get("long_tx") or 0) > 0:
            alerts.append({"level": "WARN", "code": "PG_LONG_TX",
                           "message": f"{pg['long_tx']} transaksi idle > 5 menit."})
        if (pg.get("locks_waiting") or 0) > 0:
            alerts.append({"level": "WARN", "code": "PG_LOCKS",
                           "message": f"{pg['locks_waiting']} lock menunggu."})
        # `deadlocks` bersifat kumulatif sejak statistik PostgreSQL terakhir
        # di-reset, bukan kondisi saat ini. Jangan jadikan alert boolean:
        # satu deadlock lama akan terus muncul setiap menit. Nilainya tetap
        # tersedia di payload/monitoring untuk audit manual.

    if docker:
        for c in docker.get("containers", []):
            if c.get("unhealthy"):
                alerts.append({"level": "CRITICAL", "code": "CONTAINER_UNHEALTHY",
                               "message": f"Container {c['name']} tidak sehat."})

    if worker:
        if worker.get("container_state") != "running":
            alerts.append({"level": "CRITICAL", "code": "WORKER_DOWN",
                           "message": "Container worker Bmax tidak berjalan."})
        if (worker.get("sync_stuck") or 0) > 0:
            alerts.append({"level": "WARN", "code": "SYNC_STUCK",
                           "message": f"{worker['sync_stuck']} job sync berjalan > 15 menit."})
        if (worker.get("retry_pending") or 0) >= 50:
            alerts.append({"level": "WARN", "code": "RETRY_BACKLOG",
                           "message": f"Retry queue {worker['retry_pending']} pending."})
        # Retry tunggal yang menunggu >1 jam normal saat provider lambat.
        # Alert hanya bila antrean sudah menumpuk, supaya tidak noise.
        if (worker.get("retry_pending") or 0) >= 10 and (worker.get("oldest_retry_age_min") or 0) >= 120:
            alerts.append({"level": "WARN", "code": "RETRY_OLD",
                           "message": f"Retry tertua {worker['oldest_retry_age_min']} menit ({worker['retry_pending']} pending)."})

    if redis and redis.get("state") != "running":
        alerts.append({"level": "CRITICAL", "code": "REDIS_DOWN",
                       "message": "Redis worker tidak berjalan."})

    if supabase:
        for service in supabase.get("services", []):
            if service.get("critical") and service.get("status") not in ("HEALTHY",):
                alerts.append({"level": "CRITICAL", "code": "SUPABASE_SERVICE",
                               "message": f"{service['name']} status {service['status']}."})

    return alerts


def collect(service_key: str, settings: dict) -> tuple[dict, list[str]]:
    payload: dict = {}
    errors: list[str] = []
    host = docker = pg = worker = redis = supabase = None

    for name, fn in (
        ("host", host_metrics),
        ("docker", docker_metrics),
        ("postgres", postgres_metrics),
        ("worker", worker_metrics),
        ("redis", redis_metrics),
        ("supabase", lambda: supabase_metrics(service_key)),
    ):
        try:
            value = fn()
            payload[name] = value
            if name == "host":
                host = value
            elif name == "docker":
                docker = value
            elif name == "postgres":
                pg = value
            elif name == "worker":
                worker = value
            elif name == "redis":
                redis = value
            elif name == "supabase":
                supabase = value
        except Exception as exc:  # noqa: BLE001
            errors.append(f"{name}: {str(exc)[:120]}")

    payload["alerts"] = build_alerts(host, docker, pg, worker, redis, supabase, settings)
    if errors:
        payload["alerts"].append(
            {"level": "WARN", "code": "COLLECTOR_PARTIAL",
             "message": "Sebagian metrik gagal diambil: " + "; ".join(errors)[:200]}
        )
    return payload, errors


def publish_snapshot(service_key: str, payload: dict) -> str:
    captured_at = datetime.now(timezone.utc).isoformat()
    body = json.dumps({
        "captured_at": captured_at,
        "collector_version": COLLECTOR_VERSION,
        "payload": payload,
    }).encode("utf-8")

    request = urllib.request.Request(
        f"{REST_URL}/rest/v1/system_health_snapshots",
        data=body,
        method="POST",
        headers={
            "apikey": service_key,
            "Authorization": f"Bearer {service_key}",
            "Content-Type": "application/json",
            "Prefer": "return=minimal",
        },
    )
    with urllib.request.urlopen(request, timeout=REQUEST_TIMEOUT) as response:
        if response.status not in (200, 201, 204):
            raise RuntimeError(f"insert status {response.status}")
    return captured_at


def prune_snapshots(service_key: str, retention_days: int) -> None:
    cutoff = (datetime.now(timezone.utc) - timedelta(days=retention_days)).isoformat()
    delete_url = (
        f"{REST_URL}/rest/v1/system_health_snapshots?captured_at=lt."
        + urllib.parse.quote(cutoff)
    )
    delete_req = urllib.request.Request(
        delete_url,
        method="DELETE",
        headers={
            "apikey": service_key,
            "Authorization": f"Bearer {service_key}",
            "Prefer": "return=minimal",
        },
    )
    try:
        urllib.request.urlopen(delete_req, timeout=REQUEST_TIMEOUT).close()
    except Exception:
        pass


def mark_request(service_key: str, request_id: str, fields: dict) -> None:
    api_request(
        service_key, "PATCH",
        f"/rest/v1/admin_ops_requests?id=eq.{urllib.parse.quote(request_id)}",
        fields,
    )


def verification_from(payload: dict) -> dict:
    worker = payload.get("worker") or {}
    pg = payload.get("postgres") or {}
    redis = payload.get("redis") or {}
    return {
        "worker_state": worker.get("container_state"),
        "sync_running": worker.get("sync_running"),
        "retry_pending": worker.get("retry_pending"),
        "postgres_connections": pg.get("connections"),
        "redis_state": redis.get("state"),
        "alerts": len(payload.get("alerts") or []),
    }


def process_runbooks(service_key: str, captured_at: str, payload: dict) -> int:
    try:
        pending = api_request(
            service_key, "GET",
            "/rest/v1/admin_ops_requests?status=eq.PENDING&order=requested_at.asc&limit=3&select=*",
        )
    except Exception:
        return 0
    if not isinstance(pending, list) or not pending:
        return 0

    processed = 0
    for row in pending:
        request_id = str(row.get("id") or "")
        runbook = str(row.get("runbook") or "").lower()
        if not request_id:
            continue
        try:
            mark_request(service_key, request_id, {
                "status": "RUNNING",
                "started_at": datetime.now(timezone.utc).isoformat(),
            })
        except Exception:
            continue

        try:
            if runbook in ("refresh_health", "probe_services"):
                mark_request(service_key, request_id, {
                    "status": "SUCCESS",
                    "finished_at": datetime.now(timezone.utc).isoformat(),
                    "result": {
                        "message": "Metrik terbaru berhasil diambil.",
                        "captured_at": captured_at,
                        "alerts": len(payload.get("alerts") or []),
                    },
                    "verification": verification_from(payload),
                    "error": None,
                })
                processed += 1
            elif runbook == "restart_worker":
                running = int(psql(
                    "select count(*) from sync_jobs where upper(status) = 'RUNNING'"
                ) or 0)
                if running > 0:
                    mark_request(service_key, request_id, {
                        "status": "FAILED",
                        "finished_at": datetime.now(timezone.utc).isoformat(),
                        "error": f"Dibatalkan: masih ada {running} job sync RUNNING.",
                    })
                    processed += 1
                    continue

                before = payload.get("worker") or {}
                run(f"docker restart {WORKER_CONTAINER}", timeout=60)
                time.sleep(12)
                post_state = run(
                    f"docker inspect -f '{{{{.State.Status}}}}' {WORKER_CONTAINER}"
                )
                post_payload, _ = collect(service_key, load_settings(service_key))
                post_captured = publish_snapshot(service_key, post_payload)
                ok = post_state == "running"
                mark_request(service_key, request_id, {
                    "status": "SUCCESS" if ok else "FAILED",
                    "finished_at": datetime.now(timezone.utc).isoformat(),
                    "result": {
                        "message": "Worker direstart." if ok else "Worker tidak kembali running.",
                        "captured_at": post_captured,
                        "state_before": before.get("container_state"),
                        "state_after": post_state,
                    },
                    "verification": verification_from(post_payload),
                    "error": None if ok else f"state={post_state}",
                })
                processed += 1
            else:
                mark_request(service_key, request_id, {
                    "status": "REJECTED",
                    "finished_at": datetime.now(timezone.utc).isoformat(),
                    "error": f"Runbook tidak diizinkan: {runbook}",
                })
                processed += 1
        except Exception as exc:  # noqa: BLE001
            try:
                mark_request(service_key, request_id, {
                    "status": "FAILED",
                    "finished_at": datetime.now(timezone.utc).isoformat(),
                    "error": str(exc)[:300],
                })
            except Exception:
                pass
            processed += 1
    return processed


def main() -> int:
    # Cegah dua collector berjalan bersamaan saat cron/timer tumpang tindih.
    try:
        lock = open(LOCK_FILE, "w", encoding="utf-8")
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except Exception:
        return 0

    env = read_env(ENV_FILE)
    service_key = env.get("SERVICE_ROLE_KEY") or env.get("SUPABASE_SERVICE_ROLE_KEY")
    if not service_key:
        print("collector: SERVICE_ROLE_KEY tidak ditemukan; tidak mengirim snapshot")
        return 2

    settings = load_settings(service_key)
    payload, errors = collect(service_key, settings)
    captured_at = publish_snapshot(service_key, payload)
    processed = process_runbooks(service_key, captured_at, payload)
    prune_snapshots(service_key, int(settings["snapshot_retention_days"]))

    print(
        f"collector: snapshot {captured_at} host={'ok' if 'host' in payload else 'fail'} "
        f"alerts={len(payload.get('alerts', []))} errors={len(errors)} runbooks={processed}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
