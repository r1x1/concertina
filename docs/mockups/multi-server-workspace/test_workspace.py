# /// script
# requires-python = ">=3.12"
# dependencies = ["playwright==1.65.3"]
# ///
"""Run with uv run test_workspace.py and Playwright Chromium installed."""

import unittest
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Thread

from playwright.sync_api import expect, sync_playwright


class WorkspaceTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        handler = partial(SimpleHTTPRequestHandler, directory=Path(__file__).parent)
        cls.server = ThreadingHTTPServer(("127.0.0.1", 0), handler)
        Thread(target=cls.server.serve_forever, daemon=True).start()
        cls.addClassCleanup(cls.server.server_close)
        cls.addClassCleanup(cls.server.shutdown)
        playwright = sync_playwright().start()
        cls.addClassCleanup(playwright.stop)
        cls.browser = playwright.chromium.launch()
        cls.addClassCleanup(cls.browser.close)

    def setUp(self):
        self.page = self.browser.new_page(reduced_motion="reduce")
        self.addCleanup(self.page.close)
        self.page.goto(f"http://127.0.0.1:{self.server.server_port}/")

    def activate(self, selector):
        self.page.locator(selector).press("Enter")

    def test_collapsed_servers_and_cancelled_order(self):
        rows = self.page.locator('[data-node][aria-expanded="false"]')
        expect(rows).to_have_count(4)
        self.activate('[data-reorder="workspace"]')
        self.activate('[aria-label="Move Build box up"]')
        expect(self.page.locator("#order-list .node-name").first).to_have_text("Build box")
        self.page.keyboard.press("Escape")
        expect(self.page.locator("#browser .node-name").first).to_have_text("Studio Mac")
        expect(rows).to_have_count(4)

    def test_nested_order_survives_mode_change_and_reload(self):
        self.activate('[data-task="panes"]')
        self.activate('[aria-label="Move Tests up"]')
        self.activate("#done")
        expect(self.page.locator(".pane-tile .tile-title")).to_have_text(["Neovim", "Tests", "Shell"])

        self.page.reload()
        self.page.locator('input[value="outline"]').press("ArrowRight")
        expect(self.page.locator('input[value="focus"]')).to_be_checked()
        for node in ["studio", "development", "editor"]:
            self.activate(f'[data-node="{node}"]')
        expect(self.page.locator("#browser .node-name")).to_have_text(["Neovim", "Tests", "Shell"])
        self.activate('[data-reorder="editor"]')
        expect(self.page.locator("#inline-editor")).to_be_visible()
        self.activate('[aria-label="Move Shell up"]')
        self.activate("#cancel")
        self.activate('[data-scope="development"]')
        expect(self.page.locator("#browser .node-name")).to_have_text(["Editor", "Services"])
        self.activate('[data-node="services"]')
        expect(self.page.locator("#browser .node-name")).to_have_text(["Service log", "Build"])

    def test_short_viewport_keeps_sheet_actions_reachable(self):
        self.page.set_viewport_size({"width": 390, "height": 550})
        self.activate('[data-reorder="workspace"]')
        bounds = self.page.locator("#done").bounding_box()
        self.assertGreaterEqual(bounds["y"], 0)
        self.assertLessEqual(bounds["y"] + bounds["height"], 550)


if __name__ == "__main__":
    unittest.main()
