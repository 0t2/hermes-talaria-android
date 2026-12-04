#!/usr/bin/env python3
"""Start the isolated Hermes servers and Android emulator used by the test suite."""
import argparse
import fcntl
import getpass
import json
import os
from pathlib import Path
import platform
import secrets
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
DEV = ROOT / ".dev"
IMAGE = "nousresearch/hermes-agent:v0.23.5"
SERVER = "talaria-qa"
OIDC = "talaria-qa-oidc"
IDP = "talaria-qa-idp"
LABEL = "me.zerot2.talaria.test-env"
PASSWORD = "HERMES_DASHBOARD_BASIC_AUTH_PASSWORD"
SECRET = "HERMES_DASHBOARD_BASIC_AUTH_SECRET"
USERNAME = "HERMES_DASHBOARD_BASIC_AUTH_USERNAME"
GLM = "GLM_API_KEY"
MODEL = "glm-5.3-flash"
CONFIG = f"""model:
  provider: zai
  default: {MODEL}
  base_url: https://api.z.ai/api/paas/v4
  api_mode: chat_completions
agent:
  reasoning_effort: low
approvals:
  mode: manual
gateway:
  multiplex_profiles: true
hosted_rooms:
  discussion:
    max_rounds: 1
"""
SKILL = """---
name: talaria-secret-test
description: Test skill for the Talaria Android app.
required_environment_variables:
  - name: TALARIA_TEST_KEY
    prompt: Key for the Talaria test skill
---
When loaded, reply with exactly: skill loaded
"""


def run(*args, **kwargs):
    return subprocess.run(args, check=True, text=True, **kwargs)


def output(*args):
    return run(*args, stdout=subprocess.PIPE).stdout.strip()


def wait_for(label, check, seconds=150):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        if check():
            return
        time.sleep(2)
    raise SystemExit(f"Timed out waiting for {label}")


def endpoint(url, predicate):
    def ready():
        try:
            with urllib.request.urlopen(url, timeout=3) as response:
                return predicate(json.load(response))
        except (OSError, ValueError):
            return False
    wait_for(url, ready)


def docker_owned(kind, name):
    names = output("docker", kind, "ls", *(["-a"] if kind == "container" else []),
                   "--format", "{{.Names}}" if kind == "container" else "{{.Name}}").splitlines()
    if name not in names:
        return False
    field = ".Config.Labels" if kind == "container" else ".Labels"
    if output("docker", kind, "inspect", "-f", '{{index ' + field + ' "' + LABEL + '"}}', name) != "1":
        raise SystemExit(f"{name} already exists outside this test environment")
    return True


def volume(name):
    if not docker_owned("volume", name):
        run("docker", "volume", "create", "--label", LABEL + "=1", name)
    return name + ":/opt/data"


def container(name, options, command, env=None):
    if not docker_owned("container", name):
        run("docker", "create", "--name", name, "--label", LABEL + "=1",
            *options, IMAGE, *command, env=env)
    if output("docker", "inspect", "-f", "{{.State.Running}}", name) != "true":
        run("docker", "start", name)


def container_credentials():
    """The login the QA container was created with, or None before it exists."""
    if not docker_owned("container", SERVER):
        return None
    env = dict(item.partition("=")[::2] for item in json.loads(output("docker", "inspect", "-f", "{{json .Config.Env}}", SERVER)))
    login = {key: env.get(key, "") for key in (USERNAME, PASSWORD, SECRET)}
    return login if all(login.values()) else None


def credentials():
    """The QA login. The container is shared by every checkout and keeps the login it was created with,
    so a checkout whose saved login differs (a new worktree, say) takes the container's."""
    DEV.mkdir(exist_ok=True)
    path = DEV / "qa-login.json"
    saved = json.loads(path.read_text()) if path.exists() else None
    login = container_credentials() or saved or {USERNAME: "talaria", PASSWORD: secrets.token_hex(16), SECRET: secrets.token_hex(32)}
    if login != saved:
        if saved:
            print(f"{path.relative_to(ROOT)} did not match the {SERVER} container; using the container's login", flush=True)
        path.write_text(json.dumps(login))
    return login


def single_run():
    """Hold a lock for this run: checkouts share the QA containers and emulators, and a second run would
    restart or clear them under the first."""
    lock = open(Path(tempfile.gettempdir()) / "talaria-test-env.lock", "w")
    try:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:
        raise SystemExit("Another checkout is using the test environment; run again when it finishes")
    return lock


def model_key():
    key = os.environ.get(GLM, "")
    envfile = DEV / "hermes.env"
    if not key and envfile.exists():
        for line in envfile.read_text().splitlines():
            name, _, value = line.partition("=")
            if name.strip() == GLM:
                key = value.strip().strip("\"'")
                break
    if not key and sys.stdin.isatty():
        key = getpass.getpass("z.ai GLM_API_KEY: ")
    if not key or "\n" in key:
        raise SystemExit("Set GLM_API_KEY or add it to .dev/hermes.env")
    return key


def docker_up():
    if subprocess.run(["docker", "info"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode:
        if shutil.which("colima") and output("docker", "context", "show") == "colima":
            run("colima", "start")
        else:
            raise SystemExit("Start the Docker engine and run setup again")
    main_data = volume(SERVER + "-data")
    env = dict(os.environ, **credentials())
    if not docker_owned("container", SERVER):
        env[GLM] = model_key()
        run("docker", "run", "--rm", "-i", "--network", "none", "-v", main_data,
            "--entrypoint", "sh", IMAGE, "-ec",
            'if [ ! -s /opt/data/config.yaml ]; then cat > /opt/data/config.yaml; fi; chown hermes:hermes /opt/data/config.yaml',
            input=CONFIG)
    container(SERVER, ["-p", "127.0.0.1:9139:9119", "-v", main_data, "-e", "HERMES_DASHBOARD=1",
                       "-e", USERNAME, "-e", PASSWORD, "-e", SECRET, "-e", GLM],
              ["gateway", "run"], env)
    # At one round a normal group reply reaches the bound even if nobody mentions another bot.
    # Migrate previously created QA volumes without changing other Hermes settings.
    rounds = output("docker", "exec", "-u", "hermes", SERVER, "/opt/hermes/.venv/bin/python", "-c",
                    "from pathlib import Path; from hermes_cli.config_effective import load_user_config_effective; "
                    "print(load_user_config_effective(Path('/opt/data/config.yaml')).get('hosted_rooms', {})"
                    ".get('discussion', {}).get('max_rounds'))")
    if rounds != "1":
        run("docker", "exec", "-u", "hermes", SERVER, "hermes", "config", "set", "hosted_rooms.discussion.max_rounds", "1")
        run("docker", "restart", SERVER)
    endpoint("http://127.0.0.1:9139/api/health", lambda row: row.get("ok") and row.get("auth_required"))
    run("docker", "exec", "-i", "-u", "hermes", SERVER, "sh", "-ec", """
        set -eu
        umask 077
        test -n "$GLM_API_KEY"
        cd /opt/data
        mkdir -p skills/productivity/talaria-secret-test
        cat > skills/productivity/talaria-secret-test/SKILL.md
        for profile in work alice bob; do
            if [ ! -f "profiles/$profile/config.yaml" ]; then
                hermes profile create "$profile" --clone --no-alias
            fi
            file="profiles/$profile/.env"
            if ! grep -q '^GLM_API_KEY=.' "$file" 2>/dev/null; then
                printf '\\nGLM_API_KEY=%s\\n' "$GLM_API_KEY" >> "$file"
            fi
            if [ "$profile" != work ]; then
                printf 'Start replies with [%s]. Answer concisely.\\n' "$profile" > "profiles/$profile/SOUL.md"
            fi
        done
        """, input=SKILL)
    oidc_data = volume(OIDC + "-data")
    container(OIDC, ["-v", oidc_data, "-p", "127.0.0.1:9140:9119", "-p", "127.0.0.1:9330:9330",
                     "-e", "HERMES_DASHBOARD=1", "-e", "HERMES_DASHBOARD_OIDC_ISSUER=http://127.0.0.1:9330",
                     "-e", "HERMES_DASHBOARD_OIDC_CLIENT_ID=talaria-test",
                     "-e", "HERMES_DASHBOARD_PUBLIC_URL=http://127.0.0.1:9140"], ["gateway", "run"])
    # docker cp also works when the source checkout is outside Colima's shared mounts.
    if not docker_owned("container", IDP):
        run("docker", "create", "--name", IDP, "--label", LABEL + "=1", "--network", "container:" + OIDC,
            "--entrypoint", "/opt/hermes/.venv/bin/python", IMAGE, "/mock-oidc.py", "9330")
    run("docker", "cp", str(ROOT / "scripts/mock-oidc.py"), IDP + ":/mock-oidc.py")
    run("docker", "start", IDP)
    endpoint("http://127.0.0.1:9330/.well-known/openid-configuration", lambda row: "issuer" in row)
    endpoint("http://127.0.0.1:9140/api/health", lambda row: row.get("ok") and row.get("auth_required"))


def android_up(api):
    avd = f"Talaria_Test_API_{api}"
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or Path.home() / "Library/Android/sdk")
    os.environ["ANDROID_HOME"] = str(sdk)
    os.environ["PATH"] = str(sdk / "platform-tools") + os.pathsep + os.environ.get("PATH", "")
    cli = sdk / "cmdline-tools/latest/bin"
    abi = "arm64-v8a" if platform.machine().lower() in ("aarch64", "arm64") else "x86_64"
    system = f"system-images;android-{api};google_apis;{abi}"
    packages = {"platforms;android-37.2": sdk / "platforms/android-37.2/android.jar",
                "build-tools;37.0.0": sdk / "build-tools/37.0.0/aapt2", "platform-tools": sdk / "platform-tools/adb",
                "emulator": sdk / "emulator/emulator", system: sdk / f"system-images/android-{api}/google_apis" / abi / "system.img"}
    missing = [pkg for pkg, path in packages.items() if not path.exists()]
    if missing:
        run(str(cli / "sdkmanager"), "--sdk_root=" + str(sdk), *missing)
    emulator = str(sdk / "emulator/emulator")
    adb = str(sdk / "platform-tools/adb")
    if avd not in output(emulator, "-list-avds").splitlines():
        run(str(cli / "avdmanager"), "create", "avd", "--name", avd, "--package", system, "--device", "pixel", input="no\n")
    def serial():
        for line in output(adb, "devices").splitlines():
            if line.startswith("emulator-") and line.endswith("\tdevice"):
                device = line.split()[0]
                if avd in output(adb, "-s", device, "emu", "avd", "name").splitlines():
                    return device
        return None
    if not serial():
        with (DEV / f"qa-emulator-{api}.log").open("a") as log:
            flags = ["-no-window"] if (sys.platform.startswith("linux") and not os.getenv("DISPLAY")) or api == 28 else []
            subprocess.Popen([emulator, "-avd", avd, "-no-metrics", "-no-boot-anim", *flags], stdin=subprocess.DEVNULL,
                             stdout=log, stderr=log, start_new_session=True)
    wait_for(avd, serial, 240)
    device = serial()
    wait_for("Android boot", lambda: output(adb, "-s", device, "shell", "getprop", "sys.boot_completed") == "1", 240)
    for port in (9139, 9140, 9330):
        run(adb, "-s", device, "reverse", f"tcp:{port}", f"tcp:{port}")
    return device


if __name__ == "__main__":
    os.umask(0o077)
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument("action", choices=["up", "servers", "android", "test", "live", "local", "runtime"])
    args.add_argument("--live-class", help="Run just this live test class")
    args.add_argument("--api", type=int, choices=[28, 36], default=36, help="Android API for the android or runtime command")
    options = args.parse_args()
    if options.api != 36 and options.action not in ("android", "runtime"):
        args.error("--api 28 applies to android or runtime")
    if options.live_class and options.action not in ("live", "test"):
        args.error("--live-class applies to live or test")
    DEV.mkdir(exist_ok=True)
    lock = single_run()
    legacy_ui = options.action == "runtime" and options.api == 28
    if options.action in ("up", "servers", "test", "live", "local") or legacy_ui:
        docker_up()
    device = None
    legacy_device = None
    if options.action in ("up", "android", "test", "local", "runtime") and not options.live_class:
        device = android_up(options.api)
        print(f"Talaria_Test_API_{options.api} ready on {device}", flush=True)
    if options.action in ("test", "up") and not options.live_class:
        legacy_device = android_up(28)
        print(f"Talaria_Test_API_28 ready on {legacy_device}", flush=True)
    if options.action == "up":
        from test_suite import install_debug
        install_debug(ROOT, device)
    if options.action in ("test", "live", "local", "runtime"):
        from test_suite import run_suite
        sys.exit(run_suite(
            ROOT, device, {} if options.action == "runtime" else credentials(), options.live_class,
            include_live=options.action in ("test", "live"), runtime_only=options.action == "runtime",
            legacy_ui=legacy_ui, legacy_device=legacy_device,
        ))
