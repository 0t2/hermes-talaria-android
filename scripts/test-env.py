#!/usr/bin/env python3
"""Start the isolated Hermes servers and Android emulator used by the test suite."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import fcntl
import getpass
from dataclasses import dataclass
from datetime import datetime
import json
import os
from pathlib import Path
import platform
import secrets
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import traceback
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
DEV = ROOT / ".dev"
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


@dataclass(frozen=True)
class Qa:
    version: str
    suffix: str
    dashboard_port: int
    oidc_port: int
    idp_port: int

    @property
    def image(self):
        return f"nousresearch/hermes-agent:v{self.version}"

    @property
    def server(self):
        return "talaria-qa" + self.suffix

    @property
    def oidc(self):
        return "talaria-qa-oidc" + self.suffix

    @property
    def idp(self):
        return "talaria-qa-idp" + self.suffix

    @property
    def containers(self):
        return self.idp, self.oidc, self.server

    @property
    def url(self):
        return f"http://127.0.0.1:{self.dashboard_port}"

    @property
    def oidc_url(self):
        return f"http://127.0.0.1:{self.oidc_port}"

    def check_images(self):
        for name in self.containers:
            if docker_owned("container", name):
                actual = output("docker", "container", "inspect", "-f", "{{.Config.Image}}", name)
                if actual != self.image:
                    raise SystemExit(f"{name} uses {actual}; expected {self.image}")
                if name != self.idp:
                    mount = output("docker", "container", "inspect", "-f",
                                   '{{range .Mounts}}{{if eq .Destination "/opt/data"}}{{.Name}}{{end}}{{end}}', name)
                    if mount != name + "-data":
                        raise SystemExit(f"{name} is missing its dedicated data volume")

    def stop(self):
        for name in self.containers:
            if docker_owned("container", name) and is_running(name):
                run("docker", "stop", name)


QA = {
    "0.23.6": Qa("0.23.6", "-0236", 9239, 9240, 9430),
    "1.0.0": Qa("1.0.0", "", 9139, 9140, 9330),
}
SUITE_ACTIONS = ("test", "live", "local", "runtime")
SETUP_LOCK = threading.Lock()
EMULATOR_LOCK = threading.Lock()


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


def is_running(name):
    return output("docker", "container", "inspect", "-f", "{{.State.Running}}", name) == "true"


def container(qa, name, options, command, env=None):
    if not docker_owned("container", name):
        run("docker", "create", "--name", name, "--label", LABEL + "=1",
            *options, qa.image, *command, env=env)
    if not is_running(name):
        run("docker", "start", name)


def container_env(name):
    if not docker_owned("container", name):
        return {}
    return dict(item.partition("=")[::2] for item in
                json.loads(output("docker", "container", "inspect", "-f", "{{json .Config.Env}}", name)))


def credentials(qa):
    env = container_env(qa.server)
    return {key: env[key] for key in (USERNAME, PASSWORD)}


def single_run():
    """Hold a lock for this run: checkouts share the QA containers and emulators, and a second run would
    restart or clear them under the first."""
    lock = open(Path(tempfile.gettempdir()) / "talaria-test-env.lock", "w")
    try:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:
        raise SystemExit("Another checkout is using the test environment; run again when it finishes")
    return lock


def model_key(qa):
    key = os.environ.get(GLM, "")
    if not key and sys.stdin.isatty():
        with SETUP_LOCK:
            key = getpass.getpass(f"Hermes {qa.version} z.ai GLM_API_KEY: ")
    if not key or "\n" in key:
        raise SystemExit("Set GLM_API_KEY to create the QA dashboard")
    return key


def prepare_docker(qa, parallel=False):
    with SETUP_LOCK:
        if subprocess.run(["docker", "info"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode:
            if shutil.which("colima") and output("docker", "context", "show") == "colima":
                run("colima", "start")
            else:
                raise SystemExit("Start the Docker engine and run setup again")
    qa.check_images()
    if not parallel:
        for other in QA.values():
            if other != qa and any(docker_owned("container", name) and is_running(name) for name in other.containers):
                raise SystemExit(f"Stop the Hermes {other.version} QA containers before starting Hermes {qa.version}")


def docker_up(qa):
    main_data = volume(qa.server + "-data")
    env = os.environ.copy()
    if not docker_owned("container", qa.server):
        env.update({USERNAME: "talaria", PASSWORD: secrets.token_hex(16), SECRET: secrets.token_hex(32), GLM: model_key(qa)})
        run("docker", "run", "--rm", "-i", "--name", qa.server + "-init", "--network", "none", "-v", main_data,
            "--entrypoint", "sh", qa.image, "-ec",
            'if [ ! -s /opt/data/config.yaml ]; then cat > /opt/data/config.yaml; fi; chown hermes:hermes /opt/data/config.yaml',
            input=CONFIG)
    container(qa, qa.server, ["-p", f"127.0.0.1:{qa.dashboard_port}:9119", "-v", main_data,
                              "-e", "HERMES_DASHBOARD=1", "-e", USERNAME, "-e", PASSWORD, "-e", SECRET, "-e", GLM],
              ["gateway", "run"], env)
    endpoint(qa.url + "/api/health", lambda row: row.get("ok") and row.get("auth_required"))
    # At one round a normal group reply reaches the bound even if nobody mentions another bot.
    # Migrate previously created QA volumes without changing other Hermes settings.
    rounds = output("docker", "exec", "-u", "hermes", qa.server, "/opt/hermes/.venv/bin/python", "-c",
                    "from pathlib import Path; from hermes_cli.config_effective import load_user_config_effective; "
                    "print(load_user_config_effective(Path('/opt/data/config.yaml')).get('hosted_rooms', {})"
                    ".get('discussion', {}).get('max_rounds'))")
    if rounds != "1":
        run("docker", "exec", "-u", "hermes", qa.server, "hermes", "config", "set", "hosted_rooms.discussion.max_rounds", "1")
        run("docker", "restart", qa.server)
    endpoint(qa.url + "/api/health", lambda row: row.get("ok") and row.get("auth_required"))
    run("docker", "exec", "-i", "-u", "hermes", qa.server, "sh", "-ec", """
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
            if [ "$profile" != work ]; then
                printf 'Start replies with [%s]. Answer concisely.\n' "$profile" > "profiles/$profile/SOUL.md"
            fi
        done
        """, input=SKILL)
    configure_profile_models(qa)
    oidc_data = volume(qa.oidc + "-data")
    container(qa, qa.oidc, ["-v", oidc_data, "-p", f"127.0.0.1:{qa.oidc_port}:9119",
                           "-p", f"127.0.0.1:{qa.idp_port}:{qa.idp_port}",
                           "-e", "HERMES_DASHBOARD=1", "-e", f"HERMES_DASHBOARD_OIDC_ISSUER=http://127.0.0.1:{qa.idp_port}",
                           "-e", "HERMES_DASHBOARD_OIDC_CLIENT_ID=talaria-test",
                           "-e", f"HERMES_DASHBOARD_PUBLIC_URL={qa.oidc_url}"], ["gateway", "run"])
    # docker cp also works when the source checkout is outside Colima's shared mounts.
    if not docker_owned("container", qa.idp):
        run("docker", "create", "--name", qa.idp, "--label", LABEL + "=1", "--network", "container:" + qa.oidc,
            "--entrypoint", "/opt/hermes/.venv/bin/python", qa.image, "/mock-oidc.py", str(qa.idp_port))
    run("docker", "cp", str(ROOT / "scripts/mock-oidc.py"), qa.idp + ":/mock-oidc.py")
    if not is_running(qa.idp):
        run("docker", "start", qa.idp)
    endpoint(f"http://127.0.0.1:{qa.idp_port}/.well-known/openid-configuration", lambda row: "issuer" in row)
    endpoint(qa.oidc_url + "/api/health", lambda row: row.get("ok") and row.get("auth_required"))


def configure_profile_models(qa):
    # Routed profiles cannot use the dashboard process's credentials. Keep those profiles
    # on a loopback model endpoint that authenticates upstream with the QA process environment.
    profiles = output("docker", "exec", "-u", "hermes", qa.server, "sh", "-ec", """
        cd /opt/data
        for profile in work alice bob; do
            if ! grep -q '^GLM_API_KEY=.' "profiles/$profile/.env" 2>/dev/null; then
                printf '%s\n' "$profile"
            fi
        done
    """).splitlines()
    if not profiles:
        return
    proxy = "/tmp/talaria-qa-model.py"
    run("docker", "cp", str(ROOT / "scripts/test-model-proxy.py"), qa.server + ":" + proxy)

    def proxy_ready():
        return subprocess.run(
            ["docker", "exec", "-u", "hermes", qa.server, "/opt/hermes/.venv/bin/python", "-c",
             "from urllib.request import urlopen; urlopen('http://127.0.0.1:9281/health', timeout=2)"],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
        ).returncode == 0

    if not proxy_ready():
        run("docker", "exec", "-d", "-u", "hermes", qa.server, "/opt/hermes/.venv/bin/python", proxy, MODEL)
        wait_for("QA profile model endpoint", proxy_ready, seconds=30)
    run("docker", "exec", "-u", "hermes", qa.server, "/opt/hermes/.venv/bin/python", "-c", """
from pathlib import Path
import sys
from hermes_cli.config_backend import read_config_doc, write_config_document

model = sys.argv[1]
endpoint = {
    'name': 'QA model',
    'base_url': 'http://127.0.0.1:9281/v1',
    'transport': 'chat_completions',
    'default_model': model,
    'models': {model: {}},
}
for name in sys.argv[2:]:
    path = Path('/opt/data/profiles') / name / 'config.yaml'
    config = read_config_doc(path)
    providers = config.setdefault('providers', {})
    settings = config['model']
    if providers.get('qa-model') != endpoint or settings.get('provider') != 'custom:qa-model':
        providers['qa-model'] = endpoint
        settings.update(provider='custom:qa-model', base_url=endpoint['base_url'])
        write_config_document(path, config)
""", MODEL, *profiles)


def dashboard_dialect(qa):
    probe = subprocess.run(
        ["docker", "exec", "-i", "-u", "hermes", qa.server, "/opt/hermes/.venv/bin/python", "-", "dialect"],
        input=(ROOT / "scripts/test-cross-client-fixture.py").read_text(), text=True, capture_output=True,
    )
    dialect = probe.stdout.strip()
    if probe.returncode or dialect not in ("legacy", "session_authority"):
        raise SystemExit("Could not read gateway.ready from the QA dashboard")
    return dialect


def android_up(api, qa):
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
    port = 5554 if api == 36 else 5556
    device = f"emulator-{port}"

    def serial():
        if not any(line.split()[:2] == [device, "device"] for line in output(adb, "devices").splitlines()):
            return None
        if avd not in output(adb, "-s", device, "emu", "avd", "name").splitlines():
            raise SystemExit(f"{device} is not the dedicated {avd} emulator")
        return device

    if not serial() and not any(line.split()[:1] == [device] for line in output(adb, "devices").splitlines()):
        with (DEV / f"qa-emulator-{api}.log").open("a") as log:
            flags = ["-no-window"] if (sys.platform.startswith("linux") and not os.getenv("DISPLAY")) or api == 28 else []
            subprocess.Popen([emulator, "-avd", avd, "-port", str(port), "-no-metrics", "-no-boot-anim", *flags],
                             stdin=subprocess.DEVNULL, stdout=log, stderr=log, start_new_session=True)
    wait_for(avd, serial, 240)
    wait_for("Android boot", lambda: output(adb, "-s", device, "shell", "getprop", "sys.boot_completed") == "1", 240)
    for port in (qa.dashboard_port, qa.oidc_port, qa.idp_port):
        run(adb, "-s", device, "reverse", f"tcp:{port}", f"tcp:{port}")
    return device


def run_version(options, qa, report=None, parallel=False, live_first=False):
    if options.action == "stop":
        qa.stop()
        return 0
    legacy_ui = options.action == "runtime" and options.api == 28
    uses_servers = options.action in ("up", "servers", "test", "live", "local") or legacy_ui

    docker_prepared = False
    setup_complete = False
    try:
        if uses_servers:
            prepare_docker(qa, parallel)
            docker_prepared = True
            docker_up(qa)
        device = None
        legacy_device = None
        # Two versions that run together ask for the same emulators: the second finds them started.
        with EMULATOR_LOCK:
            if options.action in ("up", "android", "test", "local", "runtime") and not options.live_class:
                device = android_up(options.api, qa)
                print(f"Talaria_Test_API_{options.api} ready on {device}", flush=True)
            if options.action in ("test", "up") and not options.live_class:
                legacy_device = android_up(28, qa)
                print(f"Talaria_Test_API_28 ready on {legacy_device}", flush=True)
        if options.action == "up":
            from test_suite import install_debug
            install_debug(ROOT, device, qa.url)
        if report:
            from test_suite import run_suite
            login = credentials(qa) if uses_servers else {}
            dialect = dashboard_dialect(qa) if uses_servers else None
            setup_complete = True
            return run_suite(
                ROOT, report, device, qa, login, dialect, options.live_class,
                include_live=options.action in ("test", "live"), runtime_only=options.action == "runtime",
                legacy_ui=legacy_ui, legacy_device=legacy_device, live_only=options.action == "live",
                live_first=live_first,
            )
        return 0
    except (SystemExit, Exception) as error:
        if not report:
            raise
        record_failure(report, "runner" if setup_complete else "setup", error)
        return 1
    finally:
        if report and docker_prepared:
            try:
                qa.stop()
            except (SystemExit, Exception) as error:
                record_failure(report, "cleanup", error)


def write_summary(path, summary):
    path.write_text(json.dumps(summary, indent=2) + "\n")


def record_failure(report, phase, error):
    path = report / "summary.json"
    summary = json.loads(path.read_text())
    # Keep fixture arguments out of reports, including in chained subprocess exceptions.
    cause = error
    seen = set()
    while cause is not None and id(cause) not in seen:
        seen.add(id(cause))
        if isinstance(cause, (subprocess.CalledProcessError, subprocess.TimeoutExpired)):
            cause.cmd = "<command arguments omitted>"
        cause = cause.__cause__ or cause.__context__
    reason = str(error) or type(error).__name__
    summary[phase] = {"ok": False, "reason": reason}
    write_summary(path, summary)
    details = "".join(traceback.format_exception(type(error), error, error.__traceback__))
    (report / f"{phase}-error.log").write_text(details)
    print(f"Hermes {summary['hermes_version']} {phase} failed\n{details}", file=sys.stderr, end="", flush=True)


def run_with_report(options, qa, stamp, parallel=False, live_first=False):
    started = time.monotonic()
    report = DEV / "test-results" / f"{stamp}-hermes-{qa.version}"
    report.mkdir(parents=True)
    path = report / "summary.json"
    write_summary(path, {"hermes_version": qa.version, "dashboard_dialect": None, "action": options.action})
    print(f"Hermes {qa.version} results: {report.relative_to(ROOT)}", flush=True)
    status = run_version(options, qa, report, parallel, live_first)
    summary = json.loads(path.read_text())
    summary["elapsed_seconds"] = round(time.monotonic() - started, 2)
    status = status or int("cleanup" in summary)
    write_summary(path, summary)
    return status, report, summary["elapsed_seconds"]


def run_suites(options, versions):
    started = time.monotonic()
    # The live classes need no emulator, and each version has its own QA servers. Two versions run
    # them at once; in test, the first version starts on the emulators while the second starts with
    # its live classes, and they swap when the emulators are free.
    if options.action in ("live", "test") and len(versions) > 1:
        stamp = datetime.now().strftime("%Y%m%d-%H%M%S-%f")
        with ThreadPoolExecutor(max_workers=len(versions)) as executor:
            futures = [executor.submit(run_with_report, options, qa, stamp, True, live_first=qa != versions[0])
                       for qa in versions]
        results = [future.result() for future in futures]
    else:
        results = [run_with_report(options, qa, datetime.now().strftime("%Y%m%d-%H%M%S-%f"))
                   for qa in versions]
    for qa, (status, report, elapsed) in zip(versions, results):
        outcome = "FAILED" if status else "PASSED"
        print(f"Hermes {qa.version}: {outcome} in {elapsed:.2f}s ({report.relative_to(ROOT)})", flush=True)
    if len(versions) > 1:
        print(f"All versions: {time.monotonic() - started:.2f}s", flush=True)
    return int(any(status for status, _, _ in results))


def main():
    os.umask(0o077)
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument("action", choices=["up", "servers", "android", *SUITE_ACTIONS, "stop"])
    args.add_argument("--hermes", choices=[*QA, "both"], default="1.0.0",
                      help="Hermes version (default: 1.0.0). With both, live and test run the versions together, "
                           "and test takes the emulators one version at a time. android, local, and runtime run "
                           "the versions sequentially. stop stops both QA sets.")
    args.add_argument("--live-class", help="Run just this live test class")
    args.add_argument("--api", type=int, choices=[28, 36], default=36, help="Android API for the android or runtime command")
    options = args.parse_args()
    if options.api != 36 and options.action not in ("android", "runtime"):
        args.error("--api 28 applies to android or runtime")
    if options.live_class and options.action not in ("live", "test"):
        args.error("--live-class applies to live or test")
    if options.hermes == "both" and options.action in ("up", "servers"):
        args.error(f"{options.action} requires a single Hermes version")
    versions = list(QA.values()) if options.hermes == "both" else [QA[options.hermes]]
    DEV.mkdir(exist_ok=True)
    with single_run():
        if options.action in SUITE_ACTIONS:
            return run_suites(options, versions)
        for qa in versions:
            run_version(options, qa)
    return 0


if __name__ == "__main__":
    sys.exit(main())
