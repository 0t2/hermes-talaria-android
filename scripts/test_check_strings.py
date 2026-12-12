"""Exercise the resource check using miniature Android source trees."""
import contextlib
import importlib
import io
import tempfile
import unittest
from pathlib import Path

strings = importlib.import_module("check-strings")


class StringResourcesTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.main = Path(directory.name)
        self.write("res/values/labels.xml", """<resources>
            <string name="title">Chat</string>
            <string name="brand" translatable="false">Talaria</string>
            <plurals name="messages"><item quantity="one">Message</item><item quantity="other">Messages</item></plurals>
        </resources>""")
        self.write("res/values-ja/chat.xml", """<resources>
            <string name="title">チャット</string>
            <plurals name="messages"><item quantity="other">メッセージ</item></plurals>
        </resources>""")
        self.write("Chat.kt", "listOf(android.R.string.ok, R.string.title, R.plurals.messages)")
        self.write("AndroidManifest.xml", '<application label="@string/brand"/>')

    def write(self, file, text):
        path = self.main / file
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")

    def check(self):
        output = io.StringIO()
        with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
            result = strings.check(self.main, ("ja",))
        return result, output.getvalue()

    def test_locale_can_use_other_only_and_skip_a_nontranslatable_label(self):
        status, report = self.check()
        self.assertEqual(status, 0, report)
        self.assertIn("0 possibly unused", report)

    def test_no_direct_use_is_only_a_hint(self):
        self.write("Chat.kt", "R.plurals.messages")
        status, report = self.check()
        self.assertEqual(status, 0)
        self.assertIn("Possibly unused string/title", report)

    def test_missing_translations_and_defaults_fail_together(self):
        self.write("res/values-ja/chat.xml", '<resources><string name="extra">テスト</string></resources>')
        self.write("Chat.kt", "R.string.unknown")
        status, report = self.check()
        self.assertEqual(status, 1)
        self.assertIn("values-ja missing string/title", report)
        self.assertIn("values-ja missing plurals/messages", report)
        self.assertIn("values-ja has no default for string/extra", report)
        self.assertIn("Missing default for referenced string/unknown", report)

    def test_a_missing_locale_directory_cannot_be_silently_ignored(self):
        with self.assertRaisesRegex(ValueError, "values-de"):
            strings.check(self.main, ("de",))


if __name__ == "__main__":
    unittest.main()
