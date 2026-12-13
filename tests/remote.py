"""Run with Python Playwright (1.48+) and Chromium. No TV or web server needed."""
import json
import shutil
import unittest
from pathlib import Path

from playwright.sync_api import expect, sync_playwright

ASSETS = Path(__file__).resolve().parents[1] / "assets" / "remote"
ORIGIN = "http://couchweb.test"


class RemoteTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.playwright = sync_playwright().start()
        cls.browser = cls.playwright.chromium.launch(executable_path=shutil.which("chromium"))

    @classmethod
    def tearDownClass(cls):
        cls.browser.close()
        cls.playwright.stop()

    def setUp(self):
        self.commands = []
        self.errors = []
        self.state = dict(type="state", isOnHome=False, title="TV page", url="https://example.org",
                          maxVolume=15, volume=4, videoActive=True, videoPlaying=True,
                          videoPosMs=12000, videoDurMs=60000, detectedStream=True)
        self.page = self.browser.new_page(viewport={"width": 390, "height": 844}, has_touch=True,
                                          is_mobile=True, reduced_motion="reduce")
        self.page.set_default_timeout(2500)
        self.page.on("pageerror", lambda error: self.errors.append(str(error)))
        self.page.route(ORIGIN + "/**", self.serve)
        self.page.route_web_socket("**/ws", self.connect)
        self.page.goto(ORIGIN)
        expect(self.page.locator("#status")).to_have_text("Connected")

    def tearDown(self):
        self.page.close()
        self.assertEqual(self.errors, [])

    def serve(self, route):
        name = route.request.url.removeprefix(ORIGIN + "/") or "index.html"
        path = ASSETS / name
        if path.is_file():
            route.fulfill(path=path)
        else:
            route.fulfill(status=404)

    def connect(self, socket):
        self.ws = socket
        socket.on_message(self.commands.append)
        self.update()

    def update(self, **values):
        self.state.update(values)
        self.ws.send(json.dumps(self.state))

    def sent(self, **message):
        self.page.wait_for_timeout(40)
        self.assertEqual(json.loads(self.commands[-1]), message)

    def test_remote_sizes_and_buttons(self):
        for width, height in [(320, 568), (375, 667), (390, 844), (667, 375), (1440, 900)]:
            self.page.set_viewport_size(dict(width=width, height=height))
            expect(self.page.locator("#volume")).to_be_in_viewport(ratio=1)
            self.assertTrue(self.page.locator("main").evaluate(
                "el => el.scrollWidth === el.clientWidth && el.scrollHeight === el.clientHeight"))
        for key in ("up", "left", "enter", "right", "down"):
            self.page.tap(f'[data-key="{key}"]')
            self.sent(type="key", key=key)
        self.page.tap("#play")
        self.sent(type="video", action="toggle")
        self.page.tap("#native")
        self.sent(type="native_play")
        self.page.press("#seek", "ArrowRight")
        self.sent(type="video", action="seek_to", arg=13000)
        self.page.press("#volume", "ArrowRight")
        self.sent(type="volume", dir="set", value=5)

    def test_pointer_and_scroll_do_not_click_after_drag(self):
        self.page.tap("#touchMode")
        self.page.tap("#trackpad")
        self.page.tap("#expand")
        self.page.wait_for_timeout(60)
        self.assertEqual(self.commands, ["c"])
        for selector, prefix in [("#trackpad", "m:"), ("#scrollGrip", "s:0,")]:
            self.commands.clear()
            rect = self.page.locator(selector).bounding_box()
            x, y = rect["x"] + rect["width"] / 2, rect["y"] + rect["height"] / 2
            self.page.mouse.move(x, y)
            self.page.mouse.down()
            self.page.mouse.move(x, y - 50, steps=5)
            self.page.mouse.up()
            self.page.wait_for_timeout(60)
            self.assertTrue(self.commands)
            self.assertTrue(all(command.startswith(prefix) for command in self.commands))
        self.page.reload()
        expect(self.page.locator("#trackpad")).to_be_visible()
        expect(self.page.locator("#volume")).to_be_visible()

    def test_typing_and_drafts(self):
        self.page.fill("#url", "new search")
        self.update(videoPosMs=14000)
        expect(self.page.locator("#elapsed")).to_have_text("0:14")
        expect(self.page.locator("#url")).to_have_value("new search")
        self.page.press("#url", "Enter")
        self.sent(type="navigate", url="new search")
        self.page.tap("#keyboard")
        expect(self.page.locator("#text")).to_be_focused()
        self.page.tap("#siteSearch")
        self.sent(type="focus_search")
        self.page.fill("#text", "A & B")
        self.page.press("#text", "Enter")
        self.sent(type="type_text", text="A & B", submit=True)
        expect(self.page.locator("#keyboardDialog")).not_to_be_visible()

    def test_two_fingers_scroll_without_clicking(self):
        self.page.tap("#touchMode")
        cdp = self.page.context.new_cdp_session(self.page)
        def touch(kind, *points):
            cdp.send("Input.dispatchTouchEvent", {
                "type": kind,
                "touchPoints": [dict(id=i, x=x, y=y) for i, (x, y) in enumerate(points)]
            })
        touch("touchStart", (100, 360), (160, 360))
        touch("touchMove", (100, 315), (160, 315))
        touch("touchEnd")
        self.page.wait_for_timeout(80)
        self.assertTrue(self.commands)
        self.assertTrue(all(command.startswith("s:0,") for command in self.commands))

    def test_hold_repeats_and_stops(self):
        self.page.locator(".up").hover()
        self.page.mouse.down()
        self.page.wait_for_timeout(600)
        self.page.mouse.up()
        self.page.wait_for_timeout(50)
        count = len(self.commands)
        self.assertGreaterEqual(count, 2)
        self.page.wait_for_timeout(250)
        self.assertEqual(len(self.commands), count)

    def test_http_fallback(self):
        def command(route):
            self.commands.append(route.request.post_data)
            route.fulfill(json={"ok": True})

        self.page.route(ORIGIN + "/api/state", lambda route: route.fulfill(json=self.state))
        self.page.route(ORIGIN + "/api/cmd", command)
        self.ws.close()
        self.page.wait_for_timeout(150)
        self.page.tap("#mute")
        self.sent(type="volume", dir="mute")

    def test_lists_and_preferences(self):
        item = dict(id="1", name="A < B", url="https://example.org")
        self.update(bookmarks=[item], apps=[{"package": "sample.app", "name": "Player"}])
        self.page.tap('a[href="#sites"]')
        remove = self.page.get_by_role("button", name="Remove A < B")
        remove.focus()
        self.update(videoPosMs=17000)
        expect(remove).to_be_focused()
        remove.click()
        self.page.keyboard.press("Escape")
        self.assertFalse(self.commands)
        remove.click()
        self.page.tap("#remove")
        self.sent(type="bookmark_delete", id="1")
        self.page.tap('a[href="#apps"]')
        self.page.tap("#appsList .entry")
        self.sent(type="launch_app", package="sample.app")
        self.page.tap('a[href="#settings"]')
        self.page.tap("#shield")
        self.sent(type="shield", enabled=False)
        self.page.press("#speed", "ArrowRight")
        self.sent(type="cursor_speed", value=1.1)

    def test_reconnect_without_replaying_commands(self):
        self.page.fill("#url", "pending")
        self.ws.close()
        expect(self.page.locator("#status")).to_have_text("Offline")
        self.page.press("#url", "Enter")
        expect(self.page.locator("#status")).to_have_text("Connected")
        expect(self.page.locator("#url")).to_have_value("pending")
        self.assertFalse(self.commands)


if __name__ == "__main__":
    unittest.main()
