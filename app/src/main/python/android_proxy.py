"""Android lifecycle bridge for the original TG WS Proxy Python engine."""
from __future__ import annotations

import asyncio
import base64
import json
import logging
import os
import socket
import threading
import time
from logging.handlers import RotatingFileHandler
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from urllib.parse import urlencode

from proxy.config import CFPROXY_DEFAULT_DOMAINS, coerce_domain_list, parse_dc_ip_list, proxy_config
from proxy.tg_ws_proxy import _run
from proxy.utils import DomainCensorFilter, create_ssl_context

_lock = threading.RLock()
_logs = []
_loop = None
_stop_event = None
_thread = None
_started = None
_finished = None
_failure = None
_MAX_LOGS = 1000


class _AndroidLogHandler(logging.Handler):
    def emit(self, record):
        try:
            message = self.format(record)
            with _lock:
                _logs.append({
                    "timestamp": datetime.now(timezone.utc).isoformat(),
                    "level": record.levelname,
                    "message": message,
                })
                del _logs[:-_MAX_LOGS]
        except Exception:
            self.handleError(record)


def _set_config(port, secret, dc_ips, pool_size, cf_domains, worker_domains,
                h2_enabled, cf_enabled, secure, fake_tls_domain,
                force_test_dc, proxy_protocol, buffer_kb, verbose, log_file,
                log_max_mb):
    proxy_config.host = "127.0.0.1"
    proxy_config.port = int(port)
    proxy_config.secret = str(secret).strip().lower()
    proxy_config.dc_redirects = parse_dc_ip_list(
        [part.strip() for part in str(dc_ips).split(",") if part.strip()]
    )
    proxy_config.pool_size = max(0, int(pool_size))
    proxy_config.cfproxy_user_domains = coerce_domain_list(str(cf_domains))
    proxy_config.cfproxy_worker_domains = coerce_domain_list(str(worker_domains))
    proxy_config.cfproxy_h2_media = bool(h2_enabled)
    proxy_config.fallback_cfproxy = bool(cf_enabled)
    proxy_config.disable_secure = not bool(secure)
    proxy_config.fake_tls_domain = str(fake_tls_domain).strip()
    proxy_config.force_test_dc = bool(force_test_dc)
    proxy_config.proxy_protocol = bool(proxy_protocol)
    proxy_config.buffer_size = max(4, int(buffer_kb)) * 1024
    root = logging.getLogger()
    root.handlers.clear()
    root.setLevel(logging.DEBUG if verbose else logging.INFO)
    handler = _AndroidLogHandler()
    handler.setFormatter(logging.Formatter("%(levelname)-5s %(message)s"))
    handler.addFilter(DomainCensorFilter())
    root.addHandler(handler)
    file_handler = RotatingFileHandler(
        str(log_file), maxBytes=max(1, int(float(log_max_mb) * 1024 * 1024)),
        backupCount=1, encoding="utf-8"
    )
    file_handler.setFormatter(logging.Formatter(
        "%(asctime)s  %(levelname)-5s  %(message)s", datefmt="%H:%M:%S"
    ))
    file_handler.addFilter(DomainCensorFilter())
    root.addHandler(file_handler)
    logging.getLogger("asyncio").setLevel(logging.WARNING)
    logging.getLogger("httpx").setLevel(logging.WARNING)
    logging.getLogger("httpcore").setLevel(logging.WARNING)


def start(port, secret, dc_ips, pool_size, cf_domains, worker_domains,
          h2_enabled, cf_enabled, secure, fake_tls_domain, force_test_dc,
          proxy_protocol, buffer_kb, verbose, log_file, log_max_mb=5):
    global _loop, _stop_event, _thread, _started, _finished, _failure
    with _lock:
        previous_thread = _thread
        if (previous_thread is not None and previous_thread.is_alive()
                and (_finished is None or not _finished.is_set())):
            return False
    if previous_thread is not None and previous_thread.is_alive():
        previous_thread.join(timeout=5)
        if previous_thread.is_alive():
            return False
    with _lock:
        if _thread is not None and _thread.is_alive():
            return False
        _set_config(port, secret, dc_ips, pool_size, cf_domains, worker_domains,
                    h2_enabled, cf_enabled, secure, fake_tls_domain,
                    force_test_dc, proxy_protocol, buffer_kb, verbose, log_file,
                    log_max_mb)
        from proxy.stats import stats
        stats.bytes_up = 0
        stats.bytes_down = 0
        _loop = asyncio.new_event_loop()
        _stop_event = asyncio.Event()
        _started = threading.Event()
        _finished = threading.Event()
        _failure = []
        with open(str(log_file), "a", encoding="utf-8") as stream:
            stream.write("\n--- TG WS Proxy Android session ---\n")

        def run_engine():
            global _failure
            asyncio.set_event_loop(_loop)

            async def monitor():
                task = asyncio.create_task(_run(_stop_event))
                try:
                    while not task.done():
                        if getattr(__import__("proxy.tg_ws_proxy", fromlist=["_server_instance"]),
                                   "_server_instance", None) is not None:
                            _started.set()
                            break
                        await asyncio.sleep(0.05)
                    await task
                except BaseException as exc:
                    _failure.append(exc)
                    logging.getLogger("tg-mtproto-proxy").exception(
                        "Proxy service failed: %s", exc
                    )
                finally:
                    _finished.set()

            try:
                _loop.run_until_complete(monitor())
            finally:
                pending = asyncio.all_tasks(_loop)
                for task in pending:
                    task.cancel()
                if pending:
                    _loop.run_until_complete(asyncio.gather(*pending, return_exceptions=True))
                _loop.close()

        _thread = threading.Thread(target=run_engine, name="tg-ws-proxy", daemon=True)
        _thread.start()

    deadline = time.monotonic() + 15
    while time.monotonic() < deadline:
        if _started.wait(0.1):
            return True
        if _finished.is_set():
            return False
    request_stop()
    _finished.wait(5)
    return False


def request_stop():
    if _loop is not None and _stop_event is not None and _loop.is_running():
        _loop.call_soon_threadsafe(_stop_event.set)


def is_running():
    return _thread is not None and _thread.is_alive() and not _finished.is_set()


def wait_stopped(timeout=5):
    thread = _thread
    if thread is None or thread is threading.current_thread():
        return True
    thread.join(timeout=max(0.0, float(timeout)))
    return not thread.is_alive()


def drain_logs():
    with _lock:
        records = list(_logs)
        _logs.clear()
    return json.dumps(records, ensure_ascii=False)


def get_failure():
    if not _failure:
        return ""
    return str(_failure[-1])


def get_traffic():
    """Return current engine byte counters for the Android foreground notice."""
    try:
        from proxy.stats import stats
        return json.dumps({"up": int(stats.bytes_up), "down": int(stats.bytes_down)})
    except Exception:
        return json.dumps({"up": 0, "down": 0})


def network_changed():
    """Drop stale upstream pools after Android switches Wi-Fi/cellular routes."""
    loop = _loop
    if loop is None or not loop.is_running():
        return False

    async def reset_network_state():
        from proxy.bridge import reset_tcp_backoff
        from proxy.pool import ws_pool, cf_worker_pool
        import proxy.tg_ws_proxy as engine
        reset_tcp_backoff()
        ws_pool.reset()
        cf_worker_pool.reset()
        old_h2 = engine.cf_h2_pool
        if old_h2 is not None:
            await old_h2.close()
            from proxy.cf_h2 import CfH2Pool
            engine.cf_h2_pool = CfH2Pool()
        stale_clients = [task for task in list(engine._client_tasks)
                         if task is not asyncio.current_task() and not task.done()]
        for task in stale_clients:
            task.cancel()
        if stale_clients:
            await asyncio.gather(*stale_clients, return_exceptions=True)
        log = logging.getLogger("tg-mtproto-proxy")
        log.info("Android network changed; reset upstream state and closed %d stale Telegram session(s)",
                 len(stale_clients))

    loop.call_soon_threadsafe(lambda: asyncio.create_task(reset_network_state()))
    return True


_CF_TEST_DCS = (1, 2, 3, 4, 5, 203)
_WORKER_TEST_DST = {
    1: "149.154.175.50", 2: "149.154.167.51",
    3: "149.154.175.100", 4: "149.154.167.91",
    5: "149.154.171.5", 203: "91.105.192.100",
}


def _test_websocket(connect_host, request_host, path, secure):
    port = 443 if secure else 80
    raw = socket.create_connection((connect_host, port), timeout=5)
    try:
        if secure:
            conn = create_ssl_context().wrap_socket(raw, server_hostname=connect_host)
        else:
            conn = raw
        try:
            key = base64.b64encode(os.urandom(16)).decode("ascii")
            request = (
                f"GET {path} HTTP/1.1\r\nHost: {request_host}\r\n"
                "Upgrade: websocket\r\nConnection: Upgrade\r\n"
                f"Sec-WebSocket-Key: {key}\r\nSec-WebSocket-Version: 13\r\n"
                "Sec-WebSocket-Protocol: binary\r\n\r\n"
            ).encode("ascii")
            conn.sendall(request)
            conn.settimeout(5)
            response = bytearray()
            while b"\r\n\r\n" not in response and len(response) < 8192:
                chunk = conn.recv(512)
                if not chunk:
                    break
                response.extend(chunk)
            first = bytes(response).split(b"\r\n", 1)[0].decode("utf-8", "replace")
            return "OK" if " 101 " in first else (first or "No response")
        finally:
            if conn is not raw:
                conn.close()
    finally:
        raw.close()


def connectivity_test(worker, domains, secure):
    domains = coerce_domain_list(domains)
    if worker and not domains:
        raise ValueError("Укажите домен Cloudflare Worker.")

    def test_dc(domain, dc):
        if worker:
            dst = _WORKER_TEST_DST[dc]
            path = "/apiws?" + urlencode({"dst": dst, "dc": dc, "media": 0})
            host = domain
        else:
            host = f"kws{dc}.{domain}"
            path = "/apiws"
        try:
            return dc, _test_websocket(host, host, path, bool(secure))
        except Exception as exc:
            return dc, str(exc)[:100] or type(exc).__name__

    if worker:
        domains_to_test = domains
    else:
        domains_to_test = domains or list(CFPROXY_DEFAULT_DOMAINS)

    results = []
    for domain in (domains_to_test if worker else reversed(domains_to_test)):
        with ThreadPoolExecutor(max_workers=6) as executor:
            per_dc = dict(executor.map(lambda dc: test_dc(domain, dc), _CF_TEST_DCS))
        good = [dc for dc, value in per_dc.items() if value == "OK"]
        results.append({"domain": domain, "ok": good, "failed": {
            str(dc): value for dc, value in per_dc.items() if value != "OK"
        }})
        if not worker and len(good) == len(_CF_TEST_DCS):
            break
    return json.dumps(results, ensure_ascii=False)
