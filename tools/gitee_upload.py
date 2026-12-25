"""Credential-safe transport for Gitee release attachments."""
import re
import subprocess
import tempfile
from pathlib import Path


def upload_attachment(api, repo, token, release_id, name, blob):
    """Send standard multipart fields using curl, as in Gitee's own release CLI example."""
    if not re.fullmatch(r"[A-Za-z0-9._-]+", name):
        raise ValueError("Unsafe attachment filename")
    if not re.fullmatch(r"[A-Za-z0-9._~-]+", token):
        raise ValueError("Unexpected token format")
    owner, repository = repo.split("/")
    url = f"{api}/repos/{repo}/releases/{release_id}/attach_files"
    with tempfile.TemporaryDirectory(prefix="prologue-mirror-") as directory:
        path = Path(directory) / name
        path.write_bytes(blob)
        # Keep the credential off the command line and never print responses, which
        # may expose signed URLs. Let curl set its multipart boundary.
        config = f'form-string = "access_token={token}"\n'
        proc = subprocess.run([
            "curl", "--disable", "--config", "-", "--silent", "--show-error",
            "--http1.1", "--connect-timeout", "15", "--max-time", "100",
            "--output", str(Path(directory) / "response.json"),
            "--write-out", "%{http_code} %{size_upload} %{time_total}",
            "--form-string", f"owner={owner}", "--form-string", f"repo={repository}",
            "--form-string", f"release_id={release_id}",
            "--form", f"file=@{path};filename={name};type=application/octet-stream",
            url
        ], input=config, text=True, capture_output=True)
        metrics = proc.stdout.strip().split()
        status = int(metrics[0]) if len(metrics) == 3 and metrics[0].isdigit() else 0
        uploaded = metrics[1] if len(metrics) == 3 else "unknown"
        elapsed = metrics[2] if len(metrics) == 3 else "unknown"
        print(f"Gitee upload {name}: curl={proc.returncode} HTTP={status} "
              f"bytes_sent={uploaded} seconds={elapsed}", flush=True)
        if proc.returncode:
            # Curl exit codes distinguish DNS/TLS/connect/read failures without
            # dumping stderr, auth headers or token-bearing response bodies.
            if proc.returncode in {5, 6, 7, 18, 28, 35, 52, 55, 56, 92}:
                raise ConnectionError(f"Gitee upload transport failed (curl {proc.returncode})")
            raise RuntimeError(f"Gitee upload failed (curl {proc.returncode})")
        if status in {408, 429} or status >= 500:
            raise ConnectionError(f"Gitee upload HTTP {status}")
        if not 200 <= status < 300:
            raise RuntimeError(f"Gitee upload rejected (HTTP {status})")


def request_bytes(url, *, token=None, data=None, follow=False, timeout=100):
    """Use OS-trusted TLS through curl; never put bearer credentials on argv."""
    config = ""
    if token:
        if not re.fullmatch(r"[A-Za-z0-9._~-]+", token):
            raise ValueError("Unexpected token format")
        config = f'header = "Authorization: token {token}"\n'
        if follow:
            raise ValueError("Authenticated redirect is not allowed")
    with tempfile.TemporaryDirectory(prefix="prologue-http-") as directory:
        output = Path(directory) / "response"
        args = ["curl", "--disable", "--config", "-", "--silent", "--show-error",
                "--connect-timeout", "15", "--max-time", str(timeout),
                "--output", str(output), "--write-out", "%{http_code}"]
        if follow:
            args += ["--location", "--proto-redir", "=https"]
        if data is not None:
            for key, value in data.items():
                args += ["--data-urlencode", f"{key}={value}"]
        proc = subprocess.run(args + [url], input=config, text=True, capture_output=True)
        if proc.returncode:
            raise ConnectionError(f"curl {proc.returncode}")
        status = int(proc.stdout.strip())
        return status, output.read_bytes() if output.exists() else b""
