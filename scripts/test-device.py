#!/usr/bin/env python3
"""Exercise Talaria's debug APK on a dedicated Android test emulator."""
from contextlib import contextmanager
import json
import os
from pathlib import Path
import re
import secrets
import shlex
import struct
import subprocess
import sys
import time
import unittest
from urllib.parse import urlencode
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
SERIAL, APK = sys.argv[1:3]
PACKAGE = "me.zerot2.talaria.debug"
QA_URL = os.environ["TALARIA_QA_URL"]
QA_CONTAINER = os.environ["TALARIA_QA_CONTAINER"]
USERNAME = "HERMES_DASHBOARD_BASIC_AUTH_USERNAME"
PASSWORD = "HERMES_DASHBOARD_BASIC_AUTH_PASSWORD"
MAIN = PACKAGE + "/me.zerot2.talaria.MainActivity"
TEXT = {s.get("name"): (s.text or "").replace("\\'", "'")
        for filename in ("strings.xml", "dashboard_chat.xml", "environment_settings.xml", "host_status.xml", "work.xml", "reports.xml", "scheduled_inbox_details.xml", "session_diagnostics.xml")
        for s in ET.parse(ROOT / "app/src/main/res/values" / filename).getroot().findall("string")}


def adb(*args, **kwargs):
    return subprocess.run(["adb", "-s", SERIAL, *args], text=True,
                          check=True, stdout=subprocess.PIPE, timeout=30, **kwargs).stdout.strip()


def shell(*args):
    return adb("shell", " ".join(shlex.quote(str(a)) for a in args))


def tree():
    s = adb("exec-out", "uiautomator", "dump", "/dev/tty")
    end = s.rfind("</hierarchy>")
    return [] if end < 0 else list(ET.fromstring(s[s.index("<?xml"):end + len("</hierarchy>")]).iter("node"))


def node(value, timeout=18, *, text_contains=False):
    matches = {value} if isinstance(value, str) else set(value)
    deadline = time.monotonic() + timeout
    visible = []
    while time.monotonic() < deadline:
        visible = tree()
        for n in visible:
            if text_contains and any(part in n.get("text", "") for part in matches):
                return n
            if any(n.get(attr) in matches for attr in ("text", "content-desc", "resource-id")):
                return n
    known = set(TEXT.values())
    labels = [v for n in visible for v in (n.get("text"), n.get("content-desc")) if v in known and v]
    raise AssertionError(f"Missing UI control {value!r}. Visible UI labels: {labels}")


def tap(n):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
    shell("input", "tap", (x1+x2)//2, (y1+y2)//2)


def scroll_to(value, *, text_contains=False, pane_x=None, older_first=False):
    """Scrolls down, then back up, until [value] is on screen: a page keeps where it was scrolled to,
    so what is wanted can be above as well as below."""
    # wm reports the physical size followed by any active override, in pixels.
    width, height = map(int, re.findall(r"(\d+)x(\d+)", shell("wm", "size"))[-1])
    x = width // 2 if pane_x is None else pane_x
    def visible():
        for n in tree():
            if text_contains and value in n.get("text", "") or value in (n.get("text"), n.get("content-desc")):
                return n
    directions = [(height * 4 // 5, height // 3), (height // 3, height * 4 // 5)]
    if older_first:
        directions.reverse()
    for low, high in directions:
        for _ in range(9):
            if (found := visible()) is not None:
                return found
            shell("input", "swipe", x, low, x, high, 400)
    return node(value, timeout=3, text_contains=text_contains)


def click(key):
    tap(node(TEXT[key]))


def open_history():
    click("work_search")
    if DeviceTests.api == 28:
        # On Pie, the blinking cursor prevents UI Automator from reaching idle.
        # Move focus off the single-line search field before reading its actions.
        time.sleep(1)
        shell("input", "keyevent", "KEYCODE_TAB")
    click("feed_history")


def launch(*args):
    return shell("am", "start", "-W", *args)


class DeviceTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        expected = {"emulator-5554": "Talaria_Test_API_36", "emulator-5556": "Talaria_Test_API_28"}.get(SERIAL)
        if not expected or expected not in adb("emu", "avd", "name").splitlines():
            raise RuntimeError("The UI suite requires the dedicated test AVD")
        if QA_CONTAINER not in ("talaria-qa", "talaria-qa-0236"):
            raise RuntimeError("The UI suite requires a dedicated QA dashboard")
        cls.api = int(shell("getprop", "ro.build.version.sdk"))
        adb("install", "-r", APK)
        shell("pm", "clear", PACKAGE)
        if cls.api >= 33:
            shell("pm", "grant", PACKAGE, "android.permission.POST_NOTIFICATIONS")
            shell("cmd", "locale", "set-app-locales", PACKAGE, "--locales", "en-US")
        shell("wm", "density", "320")
        shell("input", "keyevent", "KEYCODE_WAKEUP")
        shell("wm", "dismiss-keyguard")
        login = {key: os.environ[key] for key in (USERNAME, PASSWORD)}
        link = "talaria://connect?" + urlencode({"url": QA_URL, "username": login[USERNAME]})
        launch("-a", "android.intent.action.VIEW", "-d", link, "-p", PACKAGE)
        node(QA_URL)
        tap(scroll_to(TEXT["connect_continue"]))
        node(TEXT["field_password"])
        fields = [n for n in tree() if n.get("class") == "android.widget.EditText"]
        if len(fields) != 3 or fields[1].get("text") != login[USERNAME]:
            raise AssertionError("The connect link should prefill the endpoint and QA username")
        tap(fields[-1])
        # The fixture generates a hexadecimal password. Feed it over stdin so it never appears in argv or test logs.
        password = login[PASSWORD]
        if not re.fullmatch(r"[0-9a-f]{32}", password):
            raise ValueError("Unexpected QA credential format")
        adb("shell", input="input text " + password + "\ninput keyevent 66\n")
        node(TEXT["feed_agents"], 35)
        # Sign-in publishes the dashboard before the encrypted file is replaced. The first test
        # force-stops the app, so wait for that atomic replacement without reading the file.
        deadline = time.monotonic() + 25
        while shell("run-as", PACKAGE, "sh", "-c", "if test -s no_backup/dashboards.bin; then echo saved; fi") != "saved":
            if time.monotonic() >= deadline:
                raise AssertionError("The QA dashboard was not saved after sign-in")
            time.sleep(0.2)

        with (ROOT / "scripts/test-render-fixture.py").open() as fixture:
            chat = subprocess.run(["docker", "exec", "-i", "-u", "hermes", QA_CONTAINER,
                                   "/opt/hermes/.venv/bin/python", "-"],
                                  stdin=fixture, check=True, text=True, capture_output=True).stdout.strip()
        cls.fixture_chat = chat
        if not re.fullmatch(r"[A-Za-z0-9_-]+", chat):
            raise ValueError("Invalid fixture chat ID")

    def open_fixture(self):
        launch("-a", "android.intent.action.VIEW", "-d", "talaria://chat/" + self.fixture_chat, "-p", PACKAGE)

    def cross_client(self, mode, *args):
        with (ROOT / "scripts/test-cross-client-fixture.py").open() as fixture:
            result = subprocess.run(["docker", "exec", "-i", "-u", "hermes", QA_CONTAINER,
                                     "/opt/hermes/.venv/bin/python", "-", mode, *args],
                                    stdin=fixture, check=True, text=True, capture_output=True, timeout=150)
        return result.stdout.strip()

    def setUp(self):
        self.restart_at_home()

    def restart_at_home(self):
        shell("am", "force-stop", PACKAGE)
        launch("-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-n", MAIN)
        node(TEXT["feed_agents"])

    def type_prompt(self, words):
        # Verify the synthetic keystrokes before sending anything to the QA server.
        tap(next(n for n in tree() if n.get("class") == "android.widget.EditText"))
        # Give the IME a chance to settle before injecting a burst of key events.
        node(TEXT["action_attach"])
        for part in re.findall(r"\S+ *", words):
            shell("input", "text", part.replace(" ", "%s"))
        self.assertTrue(any(n.get("class") == "android.widget.EditText" and n.get("text") == words
                            for n in tree()), "The QA prompt did not reach the composer intact")
        click("action_send")

    def test_message_dates(self):
        result = shell("am", "instrument", "-w", "-r", "-e", "class",
                       "me.zerot2.talaria.TranscriptDetailsTest#messageTimesDistinguishYesterdayFromToday",
                       PACKAGE + ".test/androidx.test.runner.AndroidJUnitRunner")
        self.assertIn("OK (1 test)", result)

    def test_inbox_mark_all(self):
        chat = self.cross_client("create")
        result = shell("am", "instrument", "-w", "-r",
                       "-e", "class", "me.zerot2.talaria.NotificationSetupTest#markAllConfirmsBeforeWritingToTheDashboard",
                       "-e", "inboxChat", chat,
                       PACKAGE + ".test/androidx.test.runner.AndroidJUnitRunner")
        self.assertIn("OK (1 test)", result)

    def test_notification_summary_follows_remaining_chat(self):
        self.reply_notification("summaryOpensInboxThenTheOnlyRemainingChat")

    def test_reply_notification_back_preserves_draft(self):
        self.reply_notification("tappingAnotherReplyTwiceReturnsToTheDraft")

    def test_hidden_inbox_notification_back_preserves_draft(self):
        self.reply_notification("hiddenInboxStillReturnsToTheDraft")

    def reply_notification(self, method):
        first = self.cross_client("create")
        second = self.cross_client("create")
        result = shell("am", "instrument", "-w", "-r",
                       "-e", "class", "me.zerot2.talaria.NotificationSetupTest#" + method,
                       "-e", "firstChat", first, "-e", "secondChat", second,
                       PACKAGE + ".test/androidx.test.runner.AndroidJUnitRunner")
        self.assertIn("OK (1 test)", result)

    def test_tap_active_reply_notification(self):
        def start_reply(marker):
            chat = self.cross_client("create")
            launch("-a", "android.intent.action.VIEW", "-d", "talaria://chat/" + chat, "-p", PACKAGE)
            title = "QA cross-client " + chat[-8:]
            node("Initial reply", timeout=35)
            message = "Use your terminal tool to run exactly sleep 150 then reply " + marker
            self.type_prompt(message)
            node(TEXT["action_stop"])
            click("action_back")
            node(TEXT["feed_agents"])
            return title

        def tap_notice(label):
            shell("cmd", "statusbar", "expand-notifications")
            try:
                # A one-second chronometer keeps uiautomator dump waiting for an idle shade.
                result = shell("am", "instrument", "-w", "-r", "-e", "title", label,
                               PACKAGE + ".test/me.zerot2.talaria.NotificationProbe")
                position = re.search(r"notice=(\d+),(\d+)", result)
                checks = re.findall(r"(?:shade|counter|titleFound)=true", result)
                self.assertIsNotNone(position, f"Expected a visible watch title and tool count, found {checks}")
                shell("input", "tap", *position.groups())
                node(TEXT["status_running"] if label == multiple else TEXT["action_stop"], timeout=30)
            finally:
                shell("cmd", "statusbar", "collapse")

        multiple = TEXT["status_running"] + " · 2"
        first = start_reply("alpha")
        tap_notice(first)
        # Tool activity can push the submitted prompt above the visible window.
        scroll_to("then reply alpha", text_contains=True)
        click("action_back")
        node(TEXT["feed_agents"])
        second = start_reply("bravo")
        tap_notice(multiple)
        node(second)
        tap(node(first))
        node(TEXT["action_stop"])
        scroll_to("then reply alpha", text_contains=True)
        click("action_stop")
        node(TEXT["action_send"], timeout=30)
        click("action_back")
        node(second)
        shell("input", "keyevent", "KEYCODE_BACK")
        node(TEXT["feed_agents"])
        tap_notice(second)
        scroll_to("then reply bravo", text_contains=True)
        click("action_stop")

    def test_reopen_while_a_steered_turn_is_running(self):
        chat = self.cross_client("create")
        self.assertRegex(chat, r"^[A-Za-z0-9_-]+$")

        def open_chat():
            launch("-a", "android.intent.action.VIEW", "-d", "talaria://chat/" + chat, "-p", PACKAGE)

        open_chat()
        node("Initial reply", timeout=35)
        opening = "Use your terminal tool to run exactly sleep 70 then reply bravo"
        self.type_prompt(opening)
        node(TEXT["action_stop"])
        self.type_prompt("7keepbravo")
        click("send_steer")
        node(TEXT["tag_steered"])
        click("action_back")
        node(TEXT["feed_agents"])
        open_chat()
        node(TEXT["action_stop"], timeout=35)

        def one_message(fragment, older_first=False):
            # A tool or the saved reading position can put either bubble outside the viewport.
            scroll_to(fragment, text_contains=True, older_first=older_first)
            visible = [n.get("text", "").lower() for n in tree()]
            self.assertEqual(sum(fragment in text for text in visible), 1)

        try:
            one_message("sleep 70 then reply bravo", older_first=True)
            # The saved position can leave only the top edge of the follow-up
            # visible. A centre swipe would start on the floating jump button.
            jump = next((n for n in tree() if n.get("content-desc") == TEXT["chat_back_to_bottom"]), None)
            if jump is not None:
                tap(jump)
            node(TEXT["tag_steered"])
            one_message("7keepbravo")
            node(TEXT["action_stop"])
            tap(next(n for n in tree() if n.get("class") == "android.widget.EditText"))
            shell("input", "text", "a")
            node(TEXT["action_send"])
            shell("input", "keyevent", "KEYCODE_DEL")
            node(TEXT["action_stop"])
        finally:
            click("action_stop")
            node(TEXT["action_send"], timeout=90)

    def test_steer_waiting_message(self):
        def field():
            return next(n for n in tree() if n.get("class") == "android.widget.EditText")

        def enter(text):
            tap(field())
            shell("input", "text", text.replace(" ", "%s"))
            click("action_send")

        click("work_search")
        click("chat_new")
        node(TEXT["action_send"])
        enter("Use your terminal tool to run exactly sleep 65 then reply OK")
        node(TEXT["action_stop"])
        enter("queuecheck")
        click("send_queue")
        node(TEXT["waiting_label"])
        click("queue_withdraw")
        node("queuecheck", text_contains=True)
        shell("input", "text", "z")
        self.assertEqual(field().get("text", "").lower(), "queuecheckz")
        shell("input", "keyevent", "KEYCODE_DEL")
        click("action_send")
        click("send_queue")
        node(TEXT["waiting_label"])
        tap(field())
        shell("input", "text", "draft")
        click("queue_steer")
        node(TEXT["tag_steered"])
        visible = [n.get("text", "").lower() for n in tree()]
        self.assertNotIn(TEXT["waiting_label"].lower(), visible)
        self.assertEqual(visible.count("queuecheck"), 1)
        self.assertEqual(field().get("text", "").lower(), "draft")
        tap(field())
        shell("input", "keyevent", "KEYCODE_MOVE_END")
        shell("input", "keyevent", *(["KEYCODE_DEL"] * len("draft")))
        node(TEXT["action_stop"])
        click("action_stop")
        # Some gateways settle the running terminal tool before closing the turn.
        node(TEXT["action_send"], timeout=90)

    def test_chat_link_trust_is_managed_in_privacy(self):
        click("tab_settings")
        tap(scroll_to(TEXT["settings_privacy"]))
        scroll_to(TEXT["trusted_domains"])
        scroll_to(TEXT["trusted_domains_hint"])

    def test_notifications_share_inbox_off_the_chat_list(self):
        for mode in ("feed_agents", "feed_recent"):
            node(TEXT[mode])
            self.assertFalse(any(n.get("text", "").startswith(TEXT["notifications_unread"] + " ") for n in tree()))
            self.open_inbox()
            node(TEXT["inbox_overview"])
            click("action_back")
            node(TEXT[mode])
            if mode == "feed_agents":
                click(mode)
                click("feed_recent")
        click("feed_recent")
        click("feed_agents")
        # Wait for the selection to take effect before the next test force-stops the app.
        node(TEXT["feed_agents"])
        node(TEXT["work_search"])

    def open_inbox(self):
        click("tab_inbox")
        node(TEXT["inbox_overview"])
        node(TEXT["inbox_reports"])
        node(TEXT["inbox_recent"])

    def open_private_inbox(self):
        self.open_inbox()
        inbox = node(TEXT["inbox_private"])
        # The lock and visible label are separate accessibility nodes.
        node(TEXT["private_inbox"])
        tap(inbox)
        node(TEXT["private_unlock"])

    def test_private_inbox_requires_unlock_before_pairing(self):
        self.open_private_inbox()
        self.assertFalse(any(n.get("class") == "android.widget.EditText" or
                             n.get("text") in (TEXT["private_code"], TEXT["private_compare"], TEXT["private_message"], TEXT["private_login"])
                             for n in tree()))
        click("action_close")
        node(TEXT["inbox_overview"])

    def test_chat_environment_shortcuts_require_https(self):
        # Keep the rendering fixture read-only even if command interception regresses.
        chat = self.cross_client("create")
        launch("-a", "android.intent.action.VIEW", "-d", "talaria://chat/" + chat, "-p", PACKAGE)
        node("Initial reply", timeout=35)
        click("action_attach")
        click("environment_quick")
        node(TEXT["environment_https"])
        click("action_close")
        self.type_prompt("/env Talaria_QA_Name")
        node(TEXT["environment_https"])
        click("action_close")
        node(TEXT["action_attach"])
        self.assertFalse(any("Talaria_QA_Name" in n.get("text", "") for n in tree()))

    def test_environment_editor_requires_https(self):
        click("tab_settings")
        tap(scroll_to(TEXT["environment_settings"]))
        node(TEXT["environment_https"])
        screen = tree()
        toggle = next(n for n in screen if n.get("checkable") == "true")
        self.assertEqual("false", toggle.get("checked"))
        self.assertEqual("false", toggle.get("enabled"))
        self.assertFalse(any(n.get("text") == TEXT["environment_add"] for n in screen))

    def test_main_menu_restores_the_default_order(self):
        click("tab_settings")
        tap(scroll_to(TEXT["settings_display"]))
        tap(scroll_to(TEXT["main_menu"]))
        first = TEXT["menu_up"] + " · " + TEXT["tab_inbox"]
        def position(label):
            return int(re.findall(r"\d+", scroll_to(label).get("bounds"))[1])

        chats = TEXT["menu_up"] + " · " + TEXT["tab_chats"]
        self.assertGreater(position(first), position(chats))
        tap(node(first))
        self.assertLess(position(first), position(chats))
        tap(scroll_to(TEXT["menu_reset"]))
        self.assertGreater(position(first), position(chats))

    def test_bots_home_survives_restart_and_can_return_to_chats(self):
        def choose_home(key):
            click("tab_settings")
            tap(scroll_to(TEXT["settings_display"]))
            scroll_to(TEXT["home_opens_on"])
            # Both chat layouts are available in Display settings.
            click(key)
            node(TEXT["interface_pending"])
            # The choice is put in place once Settings is left: back to the page, then back out of the tab.
            shell("input", "keyevent", "KEYCODE_BACK")
            node(TEXT["tab_settings"])
            shell("input", "keyevent", "KEYCODE_BACK")

        def assert_layout(key):
            # Only the active layout is shown while the dropdown is closed.
            node(TEXT["work_search"])
            node(TEXT[key])

        # The layout also survives restarting the process.
        choose_home("feed_recent")
        assert_layout("feed_recent")
        shell("am", "force-stop", PACKAGE)
        launch("-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-n", MAIN)
        assert_layout("feed_recent")
        choose_home("feed_agents")
        assert_layout("feed_agents")

    def test_agents_show_pin_icons_without_a_heading(self):
        # A fresh chat is in the first page even on a long-lived QA dashboard.
        title = "QA cross-client " + self.cross_client("create")[-8:]
        self.restart_at_home()

        def open_menu():
            row = node(title, timeout=35)
            left, top, right, bottom = map(int, re.findall(r"\d+", row.get("bounds")))
            x, y = (left + right) // 2, (top + bottom) // 2
            shell("input", "swipe", x, y, x, y, 750)

        open_menu()
        click("chat_pin")
        try:
            node(TEXT["chat_pinned"])
            self.restart_at_home()
            node(title, timeout=35)
            screen = tree()
            self.assertTrue(any(n.get("content-desc") == TEXT["chat_pinned"] for n in screen))
            self.assertFalse(any(n.get("text") == TEXT["chat_pinned"] for n in screen))
            # Scroll as histories arrive, then return to the pins. The agent must remain below them.
            width, height = map(int, re.findall(r"(\d+)x(\d+)", shell("wm", "size"))[-1])
            for start, end in [(6, 4), (3, 8)]:
                shell("input", "swipe", width // 2, height * start // 10, width // 2, height * end // 10, 250)
            node(title)
            node(TEXT["action_collapse"])
        finally:
            open_menu()
            click("chat_unpin")

    def test_new_chat_is_in_search_instead_of_the_feed_header(self):
        self.assertFalse(any(TEXT["chat_new"] in (n.get("text"), n.get("content-desc")) for n in tree()))
        click("work_search")
        click("chat_new")
        node(TEXT["action_send"])
        node(TEXT["start_in"].split("%")[0].strip(), text_contains=True)

    def test_agent_topic_can_choose_a_folder_before_sending(self):
        # A row's new topic action is scoped to that agent, even when another profile is in use.
        prefix = TEXT["minimal_new_topic"] + " · "
        deadline = time.monotonic() + 18
        while time.monotonic() < deadline:
            topic = next((n for n in tree() if n.get("content-desc", "").startswith(prefix)), None)
            if topic is not None:
                break
        else:
            self.fail("No agent with a new topic action")
        tap(topic)
        node(TEXT["action_send"])
        node(topic.get("content-desc")[len(prefix):], text_contains=True)
        node([value for key, value in TEXT.items() if key.startswith("chat_greeting_")])
        label = TEXT["start_in"].split("%")[0].strip()
        tap(node(label, text_contains=True))
        click("start_in_other")
        click("project_folder_use")
        node(label, text_contains=True)
        tap(node(label, text_contains=True))
        click("start_in_default_folder")
        node(TEXT["start_in"].replace("%1$s", TEXT["start_in_default_folder"]))

    def test_new_chat_starts_at_once_and_can_change_where(self):
        # A tap starts the chat in the default project, or Hermes' default folder when there is none.
        open_history()
        node(TEXT["action_back"])
        self.assertTrue(any(n.get("text") == TEXT["feed_history"] for n in tree()))
        click("chat_new")
        node(TEXT["action_send"])
        # Until the first message, the empty chat says where it starts, and a tap changes it.
        tap(node(TEXT["start_in"].split("%")[0].strip(), text_contains=True))
        node(TEXT["start_in_title"])
        node(TEXT["start_in_default_folder"])
        click("start_in_other")
        node(TEXT["project_folder_use"])
        shell("input", "keyevent", "KEYCODE_BACK")
        node(TEXT["action_send"])
        self.restart_at_home()
        # The default project is a setting of the profile, beside its other settings.
        click("tab_settings")
        tap(scroll_to(TEXT["profile_title"]))
        tap(scroll_to(TEXT["project_default"]))
        node(TEXT["project_default_none"])
        shell("input", "keyevent", "KEYCODE_BACK")

    def test_new_chat_beside_the_list_can_change_where_it_starts(self):
        # On a wide window the new chat opens beside the list, with the same "Start in" as on a screen of its own.
        try:
            shell("wm", "size", "2400x1600")
            open_history()
            click("chat_new")
            node(TEXT["action_send"])
            tap(node(TEXT["start_in"].split("%")[0].strip(), text_contains=True))
            node(TEXT["start_in_title"])
            click("start_in_other")
            node(TEXT["project_folder_use"])
            shell("input", "keyevent", "KEYCODE_BACK")
            # Back from the picker, the list and the new chat beside it are where they were.
            node(TEXT["action_more"])
            node(TEXT["start_in"].split("%")[0].strip(), text_contains=True)
        finally:
            shell("wm", "size", "reset")

    def test_chat_thinking_change_reports_scope_in_model_picker(self):
        self.open_fixture()
        node(TEXT["web_diagram"])
        click("usage_action")
        click("model_title_chat")
        current = node(TEXT["reasoning_title"] + " · ", text_contains=True)
        target = "reasoning_high" if current.get("text", "").endswith(TEXT["reasoning_low"]) else "reasoning_low"
        tap(current)
        click(target)
        node(TEXT["chat_setting_scope"].replace("%1$s", TEXT["reasoning_title"]), timeout=35)
        node(TEXT["reasoning_title"] + " · " + TEXT[target])

    def test_title_and_menu_open_bot_details_and_editors(self):
        self.open_fixture()
        node(TEXT["web_diagram"])
        # The usage shortcut is present even before the server reports a percentage.
        click("usage_action")
        node(TEXT["reasoning_title"])
        node(TEXT["speed_title"])
        node(TEXT["chat_context_details"])
        shell("input", "keyevent", "KEYCODE_BACK")
        # The chat's menu holds the way to the bot's details once, whatever else it offers.
        click("action_more")
        node(TEXT["bot_details"])
        self.assertEqual(1, sum(n.get("text") == TEXT["bot_details"] for n in tree()))
        click("bot_details")
        node(TEXT["bot_change_avatar"])
        shell("input", "keyevent", "KEYCODE_BACK")
        # The chat's title, beside the back button, also leads there.
        _, back_top, back_right, back_bottom = map(int, re.findall(r"-?\d+", node(TEXT["action_back"]).get("bounds")))
        titles = [n for n in tree() if n.get("text") and int(re.findall(r"-?\d+", n.get("bounds"))[0]) >= back_right
                  and back_top <= sum(map(int, re.findall(r"-?\d+", n.get("bounds"))[1::2])) // 2 <= back_bottom]
        self.assertTrue(titles, "No chat title beside the back button")
        tap(titles[0])
        node(TEXT["bot_profile_id_value"].split("%1$s")[0], text_contains=True)
        click("bot_personality")
        node(TEXT["about_soul"])
        click("action_cancel")
        # The description, colour and hiding, under the personality.
        tap(scroll_to(TEXT["bot_description"]))
        node(TEXT["bot_description_about"])
        click("action_cancel")
        tap(scroll_to(TEXT["bot_color"]))
        node(TEXT["bot_color_about"])
        node(TEXT["bot_color_auto"])
        node(TEXT["bot_color_option"].replace("%1$d", "12"))
        click("action_cancel")
        scroll_to(TEXT["bot_hide_title"])
        tap(scroll_to(TEXT["model_title_default"]))
        node("Drag handle")
        node(TEXT["model_favorite"], timeout=35)
        tap(node(TEXT["reasoning_title"] + " · ", text_contains=True))
        node(TEXT["reasoning_low"])
        shell("input", "keyevent", "KEYCODE_BACK")
        node(TEXT["model_picker_search"])
        shell("input", "keyevent", "KEYCODE_BACK")
        tap(scroll_to(TEXT["bot_change_avatar"]))
        deadline = time.monotonic() + 18
        while not any(n.get("package", "").endswith(".documentsui") for n in tree()):
            self.assertLess(time.monotonic(), deadline, "the image picker did not open")
        # DocumentsUI can reopen inside the folder of the previous selection.
        for _ in range(8):
            shell("input", "keyevent", "KEYCODE_BACK")
            if not any(n.get("package", "").endswith(".documentsui") for n in tree()):
                break
        node(TEXT["bot_change_avatar"])
        shell("input", "keyevent", "KEYCODE_BACK")
        node(TEXT["action_send"])

    def test_bots_and_room_creation(self):
        node(TEXT["feed_agents"])
        scroll_to("alice")
        click("work_search")
        click("group_new")
        node(TEXT["group_create"])
        node("alice")
        node("bob")

    def test_two_bot_chats_side_by_side_on_a_wide_window(self):
        # On a wide window a tapped bot opens beside the list, and a long press opens a second beside the first.
        try:
            shell("wm", "size", "2560x1600")
            # Expanded recent chats can push the next agent below the fold.
            left, _, right, _ = map(int, re.findall(r"\d+", node(TEXT["feed_agents"]).get("bounds")))
            pane_x = (left + right) // 2
            tap(scroll_to("alice", pane_x=pane_x))
            node(TEXT["action_send"])
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", scroll_to("bob", pane_x=pane_x).get("bounds")))
            shell("input", "swipe", (x1 + x2) // 2, (y1 + y2) // 2, (x1 + x2) // 2, (y1 + y2) // 2, 800)
            click("chat_open_beside")
            deadline = time.monotonic() + 18
            while sum(n.get("content-desc") == TEXT["action_send"] or n.get("text") == TEXT["action_send"] for n in tree()) < 2:
                self.assertLess(time.monotonic(), deadline, "Two chats side by side")
            actions = [n.get("content-desc") for n in tree()]
            self.assertEqual(2, actions.count(TEXT["usage_action"]))
            self.assertNotIn(TEXT["minimal_call"], actions)
            # Back closes the second chat and leaves the first.
            shell("input", "keyevent", "KEYCODE_BACK")
            node(TEXT["action_send"])
        finally:
            shell("wm", "size", "reset")

    def test_website_login_editor_opens_without_saving(self):
        self.open_fixture()
        node(TEXT["web_diagram"])
        click("action_more")
        click("credentials_title")
        tap(node(TEXT["credentials_title"], text_contains=True))
        click("credentials_save")
        node(TEXT["credentials_site"])
        node(TEXT["credentials_user"])
        node(TEXT["credentials_password"])
        node(TEXT["environment_pick"])
        click("action_close")

    def test_scheduled_inbox_has_its_own_tab(self):
        click("tab_inbox")
        click("inbox_reports")
        node(TEXT["chat_unread"])
        click("inbox_all_bots")
        node("@default", text_contains=True)
        tap(node("@default", text_contains=True))
        node(TEXT["action_refresh"])
        click("feed_routines")
        node(TEXT["cron_title"])
        click("tab_inbox")
        click("inbox_reports")
        node(TEXT["chat_unread"])
        node(TEXT["inbox_all_bots"])
        click("tab_chats")
        node(TEXT["feed_agents"])

    def test_account_and_dashboard(self):
        click("tab_settings")
        # The dashboard's card in Settings leads to the account page: who is signed in, where, and the connection.
        scroll_to(TEXT["settings_dashboard_section"])
        tap(scroll_to(TEXT["connection_ready"], text_contains=True))
        node(TEXT["home_signed_in_as"])
        node("127.0.0.1", text_contains=True)
        click("action_back")
        # The saved dashboards are listed from the chats' menu.
        click("tab_chats")
        open_history()
        click("action_more")
        click("dashboards_title")
        node(TEXT["dashboards_title"])
        node("127.0.0.1", text_contains=True)

    def test_long_press_chat_without_opening(self):
        open_history()
        node(TEXT["action_back"])
        # The shared rendering fixture can be many pages back after other runs. Use a visible chat.
        deadline = time.monotonic() + 35
        while time.monotonic() < deadline:
            n = next((row for row in tree() if row.get("long-clickable") == "true" and
                      any(child.get("text") for child in row.iter("node"))), None)
            if n is not None:
                break
        else:
            self.fail("No chat available for a long press")
        title = next(child.get("text") for child in n.iter("node") if child.get("text"))
        left, top, right, bottom = map(int, re.findall(r"\d+", n.get("bounds")))
        x, y = (left + right) // 2, (top + bottom) // 2
        shell("input", "swipe", x, y, x, y, 750)
        node(TEXT["chat_copy_id"])
        node([TEXT["notify_action_read"], TEXT["chat_mark_unread"]])
        shell("input", "keyevent", "KEYCODE_BACK")
        node(title)
        self.assertFalse(any(row.get("content-desc") == TEXT["action_send"] for row in tree()))

    def test_topic_retry_reports_failure_and_recovers_after_reconnecting(self):
        # Only disconnect this test emulator from its own loopback QA dashboard.
        port = {"talaria-qa": "9139", "talaria-qa-0236": "9239"}[QA_CONTAINER]
        self.assertEqual(QA_URL, "http://127.0.0.1:" + port)
        endpoint = "tcp:" + port
        button = TEXT["feed_topics"] + " · " + TEXT["action_retry"]
        title = "QA cross-client " + self.cross_client("create")[-8:]
        self.restart_at_home()
        node(title, timeout=35)
        adb("reverse", "--remove", endpoint)
        try:
            self.restart_at_home()
            tap(node(button, timeout=35))
            node(TEXT["topics_still_partial"], timeout=35)
        finally:
            adb("reverse", endpoint, endpoint)
        # The roster reconnects independently. Its error banner above Retry can
        # disappear between the accessibility dump and the coordinate tap.
        banner = TEXT["chats_stale"].split("%1$s")[0]
        deadline = time.monotonic() + 25
        while time.monotonic() < deadline:
            screen = tree()
            if any(n.get("text", "").startswith(banner) for n in screen):
                continue
            retry = next((n for n in screen if n.get("text") == button), None)
            if retry is not None:
                tap(retry)
                break
        else:
            self.fail("The roster did not reconnect with the topic retry button visible")
        node(title, timeout=35)
        self.assertFalse(any(n.get("text") in (button, TEXT["topics_still_partial"]) for n in tree()))

    def test_returning_from_a_chat_keeps_the_scrolled_agent_in_place(self):
        # One agent is a single list item even when its topics fill the screen.
        titles = ["QA cross-client " + self.cross_client("create")[-8:] for _ in range(6)]
        old_size = re.search(r"Override size: (\d+x\d+)", shell("wm", "size"))
        try:
            shell("wm", "size", "720x1100")
            self.restart_at_home()
            node([titles[-1], TEXT["chat_pinned"]], timeout=35)
            first = scroll_to(titles[-1])
            left, top, right, bottom = map(int, re.findall(r"\d+", first.get("bounds")))
            x, y = (left + right) // 2, (top + bottom) // 2
            shell("input", "swipe", x, y, x, y - 180, 500)
            rows = [n for n in tree() if n.get("text") in titles]
            self.assertTrue(rows, "Expected a recent chat after scrolling")
            self.assertFalse(any(n.get("text") == titles[-1] and n.get("bounds") == first.get("bounds") for n in rows))
            row = rows[len(rows) // 2]
            before = row.get("bounds")
            tap(row)
            node("Initial reply", timeout=35)
            click("action_back")
            node(TEXT["feed_agents"])
            self.assertEqual(before, node(row.get("text")).get("bounds"))
        finally:
            shell("wm", "size", old_size[1] if old_size else "reset")

    def test_agent_activity_survives_collapse(self):
        title = "QA cross-client " + self.cross_client("create")[-8:]
        self.restart_at_home()
        node(title, timeout=35)
        activity = " · " + TEXT["time_just_now"]
        node(activity, text_contains=True)
        click("action_collapse")
        try:
            node(TEXT["feed_topics"])
            node(activity, text_contains=True)
            self.assertFalse(any(n.get("text") == title for n in tree()))
        finally:
            click("feed_topics")
        node(title)

    def test_agents_default_open_and_remember_a_folded_group(self):
        node(TEXT["action_collapse"])
        self.assertFalse(any(n.get("text") == TEXT["chat_unread"] for n in tree()))
        click("action_collapse")
        node(TEXT["feed_topics"])
        self.restart_at_home()
        click("feed_topics")
        node(TEXT["action_collapse"])
        click("feed_agents")
        click("feed_recent")
        node(TEXT["feed_recent"])
        click("feed_recent")
        click("feed_agents")
        node(TEXT["action_collapse"])
        self.assertFalse(any(n.get("content-desc") == TEXT["feed_history"] for n in tree()))
        click("work_search")
        click("bot_new")
        node(TEXT["bot_new_about"])
        click("action_back")
        click("work_search")
        shell("input", "text", "folder")
        click("feed_history")
        node(TEXT["action_back"])

    def test_chat_filters_and_destinations(self):
        click("feed_agents")
        tap(scroll_to(TEXT["chat_unread"]))
        click("feed_agents")
        click("chats_source_all")
        open_history()
        click("action_search")
        shell("input", "text", "cron")
        click("cron_title")
        node(TEXT["action_back"])

    def test_signed_out_address_and_dashboard_navigation(self):
        def check_blank_form():
            node(TEXT["field_password"])
            fields = [n for n in tree() if n.get("class") == "android.widget.EditText"]
            self.assertEqual(3, len(fields))
            self.assertTrue(all(not field.get("text") for field in fields))

        click("tab_settings")
        scroll_to(TEXT["settings_dashboard_section"])
        tap(scroll_to(TEXT["connection_ready"], text_contains=True))
        tap(scroll_to(TEXT["action_sign_out"]))
        node(QA_URL)
        node(TEXT["dashboards_add"])
        tap(node(QA_URL))
        shell("input", "keyevent", "KEYCODE_MOVE_END")
        shell("input", "text", "1")
        node(QA_URL + "1")
        click("dashboards_add")
        check_blank_form()
        click("action_back")
        node(QA_URL + "1")
        click("action_back")
        node(TEXT["dashboards_title"])
        tap(node(QA_URL, text_contains=True))
        node(QA_URL)
        shell("input", "keyevent", "KEYCODE_BACK")
        node(TEXT["dashboards_title"])
        click("dashboards_add")
        check_blank_form()
        click("action_back")
        tap(node(QA_URL, text_contains=True))
        node(QA_URL)
        # Restore the QA session for subsequent tests, with the original saved address.
        fields = [n for n in tree() if n.get("class") == "android.widget.EditText"]
        self.assertEqual(3, len(fields))
        tap(fields[-1])
        adb("shell", input="input text " + os.environ[PASSWORD] + "\ninput keyevent 66\n")
        node(TEXT["feed_agents"], 35)

    def test_archived_chats(self):
        open_history()
        click("action_more")
        click("chats_archived")
        node(TEXT["chats_archived"])
        # The QA dashboard persists across suites. A populated archive must
        # offer restoration, never the regular list's Archive action.
        deadline = time.monotonic() + 35
        while time.monotonic() < deadline:
            screen = tree()
            if any(n.get("text") == TEXT["chats_archived_empty"] for n in screen):
                return
            row = next((n for n in screen if n.get("long-clickable") == "true" and
                        any(child.get("text") for child in n.iter("node"))), None)
            if row is not None and any(n.get("text") == TEXT["chats_archived"] for n in screen):
                left, top, right, bottom = map(int, re.findall(r"\d+", row.get("bounds")))
                x, y = (left + right) // 2, (top + bottom) // 2
                shell("input", "swipe", x, y, x, y, 750)
                scroll_to(TEXT["chat_unarchive"])
                shell("input", "keyevent", "KEYCODE_BACK")
                return
        self.fail("Archive did not show its empty state or any archived chats")

    def test_new_project_from_chat_list(self):
        # A search action opens the project sheet: a name, a folder on the host picked on a screen of its own, and the default.
        click("work_search")
        click("project_new")
        node(TEXT["project_name"])
        node(TEXT["project_default_set"])
        click("project_folder_choose")
        node(TEXT["project_folder_use"])
        shell("input", "keyevent", "KEYCODE_BACK")
        node(TEXT["project_name"])
        click("action_cancel")
        node(TEXT["chat_new"])

    def test_schedules_boards_files_and_capabilities(self):
        for destination in ["cron_title", "board_title", "files_title", "caps_title", "host_status_title", "host_usage_title"]:
            with self.subTest(screen=destination):
                # The board is a tab of its own; the others are rows of the Settings tab.
                if destination == "board_title":
                    click("board_title")
                    # It opens on the Recent page, or on the board picked last.
                    node({TEXT["recent_title"], "Default", TEXT["board_empty"], TEXT["status_ready"], TEXT["board_new_task"]})
                    continue
                home = "tab_settings"
                click(home)
                tap(scroll_to(TEXT[destination]))
                node(TEXT["action_back"])
                if destination == "caps_title":
                    node(TEXT["caps_skills"])
                elif destination == "host_status_title":
                    # Read from /api/status: the gateway's card always offers the restart, behind a confirmation.
                    node(TEXT["host_restart"], 35)
                elif destination == "host_usage_title":
                    # The work profile's totals show even for a period without chats.
                    node(TEXT["usage_tokens_in"], 35)
                elif destination == "files_title":
                    node(TEXT["files_up"])
                else:
                    node(TEXT["cron_title"])
                click("action_back")
                node(TEXT[home])

    def test_seeded_transcript_displays_code_and_diagram(self):
        self.open_fixture()
        webview = shell("dumpsys", "webviewupdate")
        if re.search(r"Current WebView package .*?, 66\.", webview):
            node(TEXT["web_diagram_failed"], 30)
            node("mermaid")
            # The original diagram can be read and copied when the old WebView cannot render it.
            node("A[Alpha] --> B[Beta]", timeout=30, text_contains=True)
        else:
            node(TEXT["web_diagram"])
            node(TEXT["web_copy_source"])
        node("kotlin")

    def test_open_chat_receives_another_clients_message(self):
        chat = self.cross_client("create")
        self.assertRegex(chat, r"^[A-Za-z0-9_-]+$")
        launch("-a", "android.intent.action.VIEW", "-d", "talaria://chat/" + chat, "-p", PACKAGE)
        initial = node("Initial message", timeout=35)
        answer = node("Initial reply", timeout=35)
        # The first transcript opens at the bottom in chronological order.
        self.assertLess(int(re.findall(r"\d+", initial.get("bounds"))[1]), int(re.findall(r"\d+", answer.get("bounds"))[1]))
        self.assertFalse(any(n.get("content-desc") == TEXT["chat_back_to_bottom"] for n in tree()))
        marker = "Sent from another client " + secrets.token_hex(5)
        # The Android screen stays open while the other native client submits the prompt.
        with (ROOT / "scripts/test-cross-client-fixture.py").open() as fixture:
            sent = subprocess.Popen(["docker", "exec", "-i", "-u", "hermes", QA_CONTAINER,
                                     "/opt/hermes/.venv/bin/python", "-", "send", chat, marker],
                                    stdin=fixture, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True)
            try:
                node(marker, timeout=90)
            finally:
                output, _ = sent.communicate(timeout=150)
            self.assertEqual(0, sent.returncode, "The second client could not submit the prompt")
            self.assertEqual("submitted", output.strip())
        visible = tree()
        self.assertEqual(1, sum(n.get("text") == marker for n in visible))
        self.assertFalse(any(n.get("content-desc") == TEXT["chat_back_to_bottom"] for n in visible))
        click("action_back")
        # A phone deep link returns to the agent feed, where this topic may be collapsed.
        # Check the exact title in History, just as a user looking up the topic would.
        open_history()
        scroll_to("QA cross-client " + chat[-8:])

    def test_task_notice_opens_original_and_returns_to_chat(self):
        chat = self.cross_client("create", "task-notice")
        self.assertRegex(chat, r"^[A-Za-z0-9_-]+$")
        launch("-a", "android.intent.action.VIEW", "-d", "talaria://chat/" + chat, "-p", PACKAGE)
        tap(node(TEXT["notice_view_task"], timeout=45))
        node("Notes from the original task")
        shell("input", "keyevent", "KEYCODE_BACK")
        node(TEXT["notice_view_task"])
        node("Review digest", text_contains=True)

    def test_chat_receipts(self):
        for kind, labels in [
            ("job", ["receipt_job_created", "Daily digest", "0 8 * * *", "cron_deliver_local", "web_open", "latest_report"]),
            ("task", ["receipt_task_created", "Review digest", "t_1233", "writer", "web_open"]),
            ("memory", ["receipt_memory_pending", "receipt_memory_user", "action_edit"]),
        ]:
            chat = self.cross_client("create", "receipt", kind)
            self.assertRegex(chat, r"^[A-Za-z0-9_-]+$")
            launch("-a", "android.intent.action.VIEW", "-d", "talaria://chat/" + chat, "-p", PACKAGE)
            node(TEXT[labels[0]], timeout=45)
            for label in labels[1:]:
                node(TEXT.get(label, label))
            self.assertFalse(any("private text" in n.get("text", "") for n in tree()))

            if kind == "job":
                click("latest_report")
                node(TEXT["latest_report_empty"])
                click("report_less")
                node(TEXT["latest_report"])

    def test_clarification_cards(self):
        chat = self.cross_client("create", "clarify")
        self.assertRegex(chat, r"^[A-Za-z0-9_-]+$")
        launch("-a", "android.intent.action.VIEW", "-d", "talaria://chat/" + chat, "-p", PACKAGE)
        node("1. Pick targets?", timeout=45)
        node("• Web", text_contains=True)
        node("• Android", text_contains=True)
        node("2. Any notes?")
        node(TEXT["clarify_skipped"])
        # Swipe inside the transcript, above the composer and any dashboard banner.
        pane = next(n for n in tree() if n.get("scrollable") == "true"
                    and any(child.get("text") == "2. Any notes?" for child in n.iter()))
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", pane.get("bounds")))
        x = (x1 + x2) // 2
        click("reply_details")
        for _ in range(6):
            if any("choices_offered" in n.get("text", "") for n in tree()):
                return
            shell("input", "swipe", x, y2 - (y2 - y1) // 6, x, y1 + (y2 - y1) // 8, 300)
        node("choices_offered", text_contains=True)

    def test_reply_commands_keep_the_draft(self):
        chat = self.cross_client("create", "commands")
        self.assertRegex(chat, r"^[A-Za-z0-9_-]+$")
        launch("-a", "android.intent.action.VIEW", "-d", "talaria://chat/" + chat, "-p", PACKAGE)

        def pick(label):
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", node(label, text_contains=True, timeout=45).get("bounds")))
            shell("input", "tap", x1 + min(32, (x2 - x1) // 2), (y1 + y2) // 2)

        def draft():
            return next(n.get("text", "").strip() for n in tree() if n.get("class") == "android.widget.EditText")

        pick("/restart")
        node(TEXT["host_restart_title"])
        node(TEXT["host_restart_confirm"])
        click("action_cancel")
        self.assertNotEqual("/restart", draft())
        def model_labels():
            return sum(n.get("text") == "/model" and n.get("class") != "android.widget.EditText" for n in tree())

        before = model_labels()
        pick("/model")
        self.assertEqual("/model", draft())
        # The highlight belongs to the editable draft, without a second command label.
        self.assertEqual(before, model_labels())
        pick("/compact")
        self.assertEqual("/model", draft())
        pick("/restart")
        node(TEXT["host_restart_title"])
        click("action_cancel")
        self.assertEqual("/model", draft())

    def test_html_diagram_in_the_reply_and_full_screen(self):
        chat = self.cross_client("create", "html-diagram")
        launch("-a", "android.intent.action.VIEW", "-d", "talaria://chat/" + chat, "-p", PACKAGE)
        result = TEXT["web_diagram_unsupported"] if self.api == 28 else "Three stages drawn"
        # The inline card intercepts touches, so the WebView's text is not exposed there.
        node("talaria-qa-flow.html", timeout=45)
        click("web_open")
        node(TEXT["web_copy_source"], timeout=35)
        node(result, timeout=35)
        if self.api != 28:
            click("web_fit_diagram")
            click("web_fit_width")
            click("files_show_source")
            node("flowchart TD", text_contains=True)
            click("files_preview")
        click("action_close")
        node("talaria-qa-flow.html")

    def test_dismiss_local_preview_from_the_composer(self):
        chat = self.cross_client("local-preview")
        self.assertRegex(chat, r"^[A-Za-z0-9_-]+$")
        def open_chat():
            launch("-a", "android.intent.action.VIEW", "-d", "talaria://chat/" + chat, "-p", PACKAGE)
            node("Report ready", timeout=45)

        open_chat()
        tap(node(TEXT["preview_local"], text_contains=True))
        node("http://127.0.0.1:3010/report?sample=1")
        node(TEXT["preview_open_here"])
        click("action_cancel")
        click("preview_dismiss")
        self.assertFalse(any(n.get("content-desc") == TEXT["preview_dismiss"] for n in tree()))
        shell("am", "force-stop", PACKAGE)
        open_chat()
        self.assertFalse(any(n.get("content-desc") == TEXT["preview_dismiss"] for n in tree()))

    def test_reopen_preview_from_the_composer(self):
        chat = self.cross_client("create", "html-diagram")
        label = TEXT["files_preview"] + " · talaria-qa-flow.html"
        for visit in range(2):
            launch("-a", "android.intent.action.VIEW", "-d", "talaria://chat/" + chat, "-p", PACKAGE)
            tap(node(label, timeout=45))
            node(TEXT["web_copy_source"], timeout=35)
            click("action_close")
            node(label)
            if visit == 0:
                shell("am", "force-stop", PACKAGE)

    def test_preview_chat_documents_without_downloading(self):
        chat = self.cross_client("create", "documents")
        self.assertRegex(chat, r"^[A-Za-z0-9_-]+$")
        launch("-a", "android.intent.action.VIEW", "-d", "talaria://chat/" + chat, "-p", PACKAGE)
        tap(node("talaria-qa-preview.md", timeout=45, text_contains=True))
        node("Preview heading")
        click("files_show_source")
        node("# Preview heading", text_contains=True)
        click("files_show_rendered")
        node("Formatted notes")
        click("action_close")
        tap(node("talaria-qa-preview.csv", text_contains=True))
        node("Tea, hot")
        node("123")
        click("files_show_source")
        node('"Tea, hot",123', text_contains=True)
        click("action_close")
        tap(node("talaria-qa-preview.html", text_contains=True))
        tap(node("Try preview"))
        node("Page updated")
        click("files_show_source")
        node("<!doctype html>", text_contains=True)
        click("files_preview")
        node("Try preview")
        click("action_close")
        node("talaria-qa-preview.md", text_contains=True)

    def test_reply_link_and_large_pdf_require_confirmation(self):
        chat = self.cross_client("create", "viewer")
        self.assertRegex(chat, r"^[A-Za-z0-9_-]+$")
        launch("-a", "android.intent.action.VIEW", "-d", "talaria://chat/" + chat, "-p", PACKAGE)

        def tap_link(label):
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", node(label, timeout=45).get("bounds")))
            shell("input", "tap", x1 + min(24, (x2 - x1) // 2), (y1 + y2) // 2)

        tap_link("Documentation")
        node(TEXT["group_link_title"])
        node("https://example.com/qa")
        click("action_cancel")
        tap_link("Large PDF fixture")
        node(TEXT["files_ask_download"].split("%1$s")[0], text_contains=True)
        click("action_cancel")
        node("talaria-qa-large-preview.pdf")
        node(TEXT["files_download"])
        shell("input", "keyevent", "KEYCODE_BACK")
        node("Large PDF fixture")

    def test_open_unread_reply_at_start(self):
        chat = self.cross_client("create", "reading")
        self.assertRegex(chat, r"^[A-Za-z0-9_-]+$")
        def enter():
            launch("-a", "android.intent.action.VIEW", "-d", "talaria://chat/" + chat, "-p", PACKAGE)
        enter()
        node("Opening paragraph", text_contains=True)
        tap(node(TEXT["chat_back_to_bottom"]))
        node("Closing paragraph", text_contains=True)
        shell("input", "keyevent", "KEYCODE_BACK")
        node(TEXT["feed_agents"])
        enter()
        node("Closing paragraph", text_contains=True)
        self.assertFalse(any(n.get("content-desc") == TEXT["chat_back_to_bottom"] for n in tree()))

    def test_large_attachment_uses_the_chat_list_summary(self):
        chat = self.cross_client("create", "large")
        self.assertRegex(chat, r"^[A-Za-z0-9_-]+$")
        prompt = "Read the attached notes " + chat[-8:]
        title = "QA cross-client " + chat[-8:]
        self.restart_at_home()
        open_history()
        try:
            node(title, timeout=8)
        except AssertionError:
            # The SQLite fixture bypasses the gateway's change events. Refresh a list that still
            # shows its previous rows after the restart.
            width, height = map(int, re.findall(r"(\d+)x(\d+)", shell("wm", "size"))[-1])
            shell("input", "swipe", width // 2, height // 4, width // 2, height * 3 // 5, 500)
            # Pinned chats may fill the first screen even after the refresh.
            scroll_to(title)
        # The summary may be farther down than the title.
        scroll_to(prompt, text_contains=True)
        if self.api >= 36:
            launch("-a", "android.intent.action.VIEW", "-d", "talaria://chat/" + chat, "-p", PACKAGE)
            node(prompt, timeout=45)
            node("notes.txt", timeout=45, text_contains=True)

    def test_secondary_chat_window_restores_its_task_after_process_death(self):
        old_size = re.search(r"Override size: (\d+x\d+)", shell("wm", "size"))
        try:
            shell("wm", "size", "1520x2000")
            open_history()
            deadline = time.monotonic() + 25
            while True:
                rows = [n for n in tree() if n.get("long-clickable") == "true" and n.get("clickable") == "true"
                        and any(child.get("text") for child in n.iter("node"))]
                if rows:
                    break
                self.assertLess(time.monotonic(), deadline, "No stored chat in the QA list")
            row = rows[0]
            title = next(child.get("text") for child in row.iter("node") if child.get("text"))
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", row.get("bounds")))
            x, y = (x1 + x2) // 2, (y1 + y2) // 2
            shell("input", "swipe", x, y, x, y, 800)
            click("chat_new_window")
            node(TEXT["action_send"])
            activity = shell("dumpsys", "activity", "activities")
            task = re.search(r"WindowActivity\s+t(\d+)", activity)
            self.assertIsNotNone(task, "Chat must be in its own Android task")
            node(title)
            shell("input", "keyevent", "KEYCODE_HOME")
            old_pid = shell("pidof", PACKAGE)
            deadline = time.monotonic() + 15
            while old_pid in shell("ps", "-A").split():
                self.assertLess(time.monotonic(), deadline, "Android kept the test process alive")
                shell("am", "kill", "--user", "current", PACKAGE)
                time.sleep(.4)
            shell("am", "task", "lock", task[1])
            node(title)
            node(TEXT["action_send"])
            self.assertNotEqual(old_pid, shell("pidof", PACKAGE))
            self.assertRegex(shell("dumpsys", "activity", "activities"), r"WindowActivity\s+t" + task[1] + r"\b")
        finally:
            shell("am", "task", "lock", "stop")
            shell("wm", "size", old_size[1] if old_size else "reset")

    def test_saved_chat_draft_survives_process_restart(self):
        self.open_fixture()
        node(TEXT["web_diagram"])
        fields = [n for n in tree() if n.get("class") == "android.widget.EditText"]
        self.assertEqual(1, len(fields))
        tap(fields[0])
        deadline = time.monotonic() + 10
        while not any(n.get("class") == "android.widget.EditText" and n.get("focused") == "true" for n in tree()):
            self.assertLess(time.monotonic(), deadline, "the composer did not take keyboard focus")
        shell("input", "keycombination", "113", "29")  # Ctrl+A selects any restored draft.
        shell("input", "keyevent", "KEYCODE_DEL")
        shell("input", "text", "TalariaQADraft")
        node("TalariaQADraft")
        shell("input", "keyevent", "KEYCODE_BACK")
        shell("input", "keyevent", "KEYCODE_HOME")
        shell("am", "force-stop", PACKAGE)
        self.open_fixture()
        n = node("TalariaQADraft")
        self.assertEqual("android.widget.EditText", n.get("class"))
        self.assertEqual("true", n.get("enabled"))
        self.assertFalse(any(item.get("content-desc") == TEXT["action_stop"] or
                             item.get("text") == TEXT["prompt_waiting"] for item in tree()))

    def test_share_places_text_in_a_draft(self):
        launch("-a", "android.intent.action.SEND", "-t", "text/plain",
               "--es", "android.intent.extra.TEXT", "Talaria QA share", "-p", PACKAGE)
        node(TEXT["share_title"])
        # A shared text starts a chat at once, where new chats start; the chat can change it before sending.
        click("chat_new")
        node("Talaria QA share", text_contains=True)
        node(TEXT["action_send"])

    def test_mixed_share_needs_confirmation_and_keeps_all_originals(self):
        def share():
            launch("-n", PACKAGE + ".test/me.zerot2.talaria.ShareFixture")
            node(TEXT["share_originals"].replace("%1$d", "12"))
            click("chat_new")
            node(TEXT["host_upload_title"])
            node("-11.txt", text_contains=True)

        share()
        click("action_cancel")
        node("Mixed share fixture", text_contains=True)
        self.assertFalse(any(n.get("content-desc") == TEXT["host_upload_chip"] for n in tree()))
        share()
        click("host_upload_confirm")
        # Remove each chip after observing it. This also deletes the synthetic files from the QA host.
        for index in range(12):
            suffix = (".jpg", ".mp4", ".txt")[index % 3]
            chip = node(f"-{index}{suffix}", timeout=35, text_contains=True)
            self.assertTrue(chip.get("text", "").startswith("qa-share-"))
            tap(chip)
        # Cancelling the first upload preserved its draft. Sharing again appends to that draft.
        field = node("Mixed share fixture\nMixed share fixture", text_contains=True)
        node(TEXT["action_send"])
        tap(field)
        shell("input", "keycombination", "113", "29")
        shell("input", "keyevent", "KEYCODE_DEL")
        self.assertFalse(any(n.get("content-desc") == TEXT["host_upload_chip"] for n in tree()))

    def test_cancel_picture_and_file_pickers_returns_to_chat(self):
        self.open_fixture()
        for action, packages in [
            ("attach_pictures", {"com.google.android.providers.media.module", "com.android.providers.media.module",
                                 "com.google.android.photopicker", "com.android.photopicker",
                                 "com.google.android.documentsui", "com.android.documentsui"}),
            ("attach_files", {"com.google.android.documentsui", "com.android.documentsui"}),
        ]:
            with self.subTest(action=action):
                click("action_attach")
                node(TEXT["attach_pictures"])
                node(TEXT["attach_files"])
                click(action)
                deadline = time.monotonic() + 18
                while not any(n.get("package") in packages for n in tree()):
                    self.assertLess(time.monotonic(), deadline, "the system picker did not open")
                shell("input", "keyevent", "KEYCODE_BACK")
                node(TEXT["action_attach"])
                remove_actions = {TEXT["action_remove_image"], TEXT["action_remove_file"]}
                self.assertFalse(any(n.get("content-desc") in remove_actions for n in tree()))

    def open_camera(self):
        click("action_attach")
        click("attach_capture")
        if self.api != 28:
            node(TEXT["attach_camera"])
            node(TEXT["attach_video_camera"])

    def press_capture(self, key):
        if self.api == 28 and key == "attach_camera":
            self.press_pie_shutter()
            return
        # The mode has a text label. The shutter has an accessibility description.
        deadline = time.monotonic() + 25
        while time.monotonic() < deadline:
            for n in tree():
                if n.get("content-desc") == TEXT[key] and n.get("enabled") == "true":
                    tap(n)
                    return
        self.fail("Camera shutter unavailable: " + key)

    def press_pie_shutter(self):
        # The moving preview can keep Pie's UI Automator from reaching idle.
        # Locate the white shutter with its black gap and white rim at 320 dpi.
        # The emulator can ignore a tap while binding the camera. Only retry
        # if the shutter is still there, never on the review or the draft.
        tapped = False
        deadline = time.monotonic() + 25
        while time.monotonic() < deadline:
            frame = subprocess.check_output(["adb", "-s", SERIAL, "exec-out", "screencap"], timeout=10)
            width, height, fmt = struct.unpack_from("<III", frame)
            self.assertIn(fmt, (1, 2))  # RGBA_8888 or RGBX_8888
            pixels = memoryview(frame)[-width * height * 4:]
            x = width // 2
            for y in range(height - 300, height - 120):
                offset = (y * width + x) * 4
                def light(dx):
                    return pixels[offset + 4 * dx] > 230
                if all(light(d) for d in (-71, -57, 0, 57, 71)) and not light(-64) and not light(64):
                    shell("input", "tap", x, y)
                    tapped = True
                    time.sleep(4)
                    break
            else:
                if tapped:
                    return
                time.sleep(0.5)
        self.fail("Pie camera did not transition from the shutter to review")

    def test_camera_menu_and_cancel_video(self):
        for permission in ("CAMERA", "RECORD_AUDIO"):
            shell("pm", "grant", PACKAGE, "android.permission." + permission)
        self.open_fixture()
        self.open_camera()
        click("attach_video_camera")
        self.press_capture("attach_video_camera")
        # Leave enough footage for UI Automator to find Pause before playback finishes.
        time.sleep(6)
        self.press_capture("capture_stop")
        node(TEXT["capture_use"])
        play = next(n for n in tree() if n.get("content-desc", "").startswith("Play video-"))
        tap(play)
        click("read_aloud_pause")
        node(TEXT["capture_use"])
        click("capture_retake")
        node(TEXT["attach_camera"])
        click("action_close")
        node(TEXT["action_attach"])
        self.assertFalse(any(n.get("content-desc") == TEXT["action_remove_file"] for n in tree()))
        self.open_camera()
        click("attach_video_camera")
        self.press_capture("attach_video_camera")
        self.press_capture("capture_stop")
        click("capture_use")
        click("action_remove_file")

    def test_camera_photo_returns_to_the_chat(self):
        shell("pm", "grant", PACKAGE, "android.permission.CAMERA")
        if self.api == 28:
            # Seed the draft without focusing a blinking editor on Pie.
            launch("-a", "android.intent.action.SEND", "-t", "text/plain",
                   "--es", "android.intent.extra.TEXT", "draftCheck", "-p", PACKAGE)
            node(TEXT["share_title"])
            click("chat_new")
            node("draftCheck")
        else:
            self.open_fixture()
            tap(next(n for n in tree() if n.get("class") == "android.widget.EditText"))
            shell("input", "text", "draftCheck")
        for _ in range(2):
            self.open_camera()
            self.press_capture("attach_camera")
            node(TEXT["capture_retake"])
            click("capture_use")
            node(TEXT["action_remove_image"])
        preview = None
        deadline = time.monotonic() + 15
        while time.monotonic() < deadline:
            preview = next((n for n in tree() if n.get("content-desc", "").startswith("Photo 2 of 2,")), None)
            if preview is not None:
                break
        self.assertIsNotNone(preview)
        tap(preview)
        node("2 of 2")
        width, height = map(int, re.findall(r"(\d+)x(\d+)", shell("wm", "size"))[-1])
        shell("input", "swipe", width // 6, height // 2, width * 5 // 6, height // 2, 300)
        node("1 of 2")
        # The test camera produces a 4:3 photo on a tall portrait display.
        shell("input", "tap", width // 2, height // 2)
        time.sleep(0.5)
        node("1 of 2")
        shell("input", "tap", width // 2, height * 9 // 10)
        node("draftCheck")
        for _ in range(2):
            click("action_remove_image")
        self.assertFalse(any(n.get("content-desc") == TEXT["action_remove_image"] for n in tree()))

    @contextmanager
    def temporary_device_pin(self):
        pin = str(100000 + secrets.randbelow(900000))
        disabled = shell("locksettings", "get-disabled").lower()
        self.assertIn(disabled, ("true", "false"))
        result = shell("locksettings", "set-pin", pin)
        self.assertTrue("set to" in result.lower(), "unable to set a temporary credential on the QA emulator")

        def await_prompt():
            deadline = time.monotonic() + 15
            while time.monotonic() < deadline:
                if any(n.get("package") in ("com.android.settings", "com.android.systemui")
                       and (n.get("password") == "true" or "PIN" in n.get("text", ""))
                       for n in tree()):
                    return
            self.fail("Android did not present the device credential prompt")

        def confirm_pin():
            await_prompt()
            shell("input", "text", pin)
            shell("input", "keyevent", "KEYCODE_ENTER")

        try:
            yield await_prompt, confirm_pin
        finally:
            shell("locksettings", "clear", "--old", pin)
            shell("locksettings", "set-disabled", disabled)

    def test_private_inbox_setup_draft(self):
        with self.temporary_device_pin() as (_, confirm_pin):
            self.open_private_inbox()
            click("lock_unlock")
            confirm_pin()
            click("private_assist")
            node(TEXT["private_choose"])
            tap(node("default", text_contains=True))
            draft = node(TEXT["private_request"][:40], text_contains=True)
            self.assertEqual("android.widget.EditText", draft.get("class"))
            self.assertRegex(draft.get("text", ""), r"\n\nhttps://raw\.githubusercontent\.com/0t2/talaria-cli/[a-f0-9]{40}/skills/talaria-private-inbox/SKILL\.md$")
            self.assertNotIn("description:", draft.get("text", ""))
            self.assertNotIn("talaria1.", draft.get("text", ""))

    def test_private_inbox_guides_mac_pairing(self):
        with self.temporary_device_pin() as (_, confirm_pin):
            self.open_private_inbox()
            click("lock_unlock")
            confirm_pin()
            node(TEXT["private_cli"])
            node(TEXT["private_intro"])
            self.assertFalse(any(n.get("class") == "android.widget.EditText" for n in tree()))
            click("private_assist")
            node(TEXT["private_preview"])
            click("action_cancel")
            click("private_manual")
            self.assertFalse(any(n.get("text") == "talaria pair NAME" for n in tree()))
            click("private_guide")
            click("private_missing")
            node("Talaria CLI · GitHub")
            scroll_to("make install")
            tap(scroll_to(TEXT["action_collapse"]))
            scroll_to(TEXT["private_choose_alias"])
            scroll_to("talaria pair NAME")
            scroll_to(TEXT["private_phone"])
            scroll_to(TEXT["private_keep"])
            scroll_to(TEXT["private_login"])
            scroll_to(TEXT["private_login_other"])
            click("action_close")
            scroll_to(TEXT["private_pair"])
            field = next(n for n in tree() if n.get("class") == "android.widget.EditText" and n.get("password") == "true")
            tap(field)
            self.assertTrue(any(n.get("password") == "true" and n.get("focused") == "true" for n in tree()))
            # The public test vector, never a personal pairing code.
            fixture = (ROOT / "app/src/test/java/me/zerot2/talaria/privateinbox/EnvelopeTest.kt").read_text()
            code = re.search(r'const val CODE = "([^"]+)"', fixture)[1]
            # Pace the synthetic key events so the IME can commit each part before the next one.
            for character in code:
                shell("input", "text", character)
            fields = [n for n in tree() if n.get("class") == "android.widget.EditText" and n.get("password") == "true"]
            self.assertEqual(1, len(fields))
            self.assertTrue(fields[0].get("text") == "•" * len(code), "Expected the entire pairing code to be masked")
            self.assertFalse(any(code in n.get("text", "") for n in tree()))
            if "mInputShown=true" in shell("dumpsys", "input_method"):
                shell("input", "keyevent", "KEYCODE_BACK")
            pair = scroll_to(TEXT["private_pair"])
            self.assertEqual("true", pair.get("enabled"))
            tap(pair)
            node(TEXT["private_compare"])
            node("talaria confirm NAME 630dcd2966c43366")
            node(TEXT["private_alias"])
            click("private_teach")
            node(TEXT["private_choose"])
            click("action_cancel")
            node(TEXT["providers_disconnect"])
            self.assertFalse(any(n.get("text") == TEXT["private_compare"] for n in tree()))
            click("private_guide")
            node("talaria confirm NAME 630dcd2966c43366")
            click("action_close")
            click("providers_disconnect")
            click("action_ok")

    def test_z_device_pin_unlocks_the_app(self):
        with self.temporary_device_pin() as (await_prompt, confirm_pin):
            click("tab_settings")
            tap(scroll_to(TEXT["settings_privacy"]))
            tap(scroll_to(TEXT["lock_setting"]))
            confirm_pin()
            scroll_to(TEXT["lock_after"])
            shell("am", "force-stop", PACKAGE)
            launch("-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-n", MAIN)
            # A cold start immediately asks Android to authenticate. Cancel once to inspect the gate.
            await_prompt()
            shell("input", "keyevent", "KEYCODE_BACK")
            node(TEXT["lock_title"])
            click("lock_unlock")
            confirm_pin()
            node(TEXT["feed_agents"])
            node(TEXT["work_search"])
            click("tab_settings")
            tap(scroll_to(TEXT["settings_privacy"]))
            tap(scroll_to(TEXT["lock_setting"]))
            confirm_pin()

    def test_widget_tile_and_shortcuts_are_registered(self):
        widgets = shell("dumpsys", "appwidget")
        self.assertIn(PACKAGE + "/me.zerot2.talaria.integration.widget.", widgets)
        tile = shell("cmd", "package", "query-services", "-a", "android.service.quicksettings.action.QS_TILE", "-p", PACKAGE)
        self.assertIn("NewChatTile", tile)
        shortcuts = shell("dumpsys", "shortcut").split("Package: " + PACKAGE + " ", 1)[1].split("Package: ", 1)[0]
        self.assertIn("id=new_chat", shortcuts)

    def test_traditional_chinese_on_a_wide_screen(self):
        try:
            shell("wm", "size", "2400x1600")
            shell("cmd", "locale", "set-app-locales", PACKAGE, "--locales", "zh-TW")
            translations = ET.parse(ROOT / "app/src/main/res/values-zh-rTW/strings.xml").getroot()
            work = ET.parse(ROOT / "app/src/main/res/values-zh-rTW/work.xml").getroot()
            tap(node(work.find("string[@name='work_search']").text))
            node(translations.find("string[@name='chat_new']").text)
            tap(node(work.find("string[@name='feed_history']").text))
            node(translations.find("string[@name='action_send']").text)
        finally:
            shell("wm", "size", "reset")
            shell("cmd", "locale", "set-app-locales", PACKAGE, "--locales", "en-US")


if __name__ == "__main__":
    unittest.main(argv=[sys.argv[0], *sys.argv[3:]], verbosity=2)
