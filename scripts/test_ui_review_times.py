# /// script
# requires-python = ">=3.12"
# dependencies = ["playwright==1.65.3"]
# ///
"""Check the static dates and browser-local times with uv run scripts/test_ui_review_times.py."""

from datetime import datetime, timezone
from functools import cache
from pathlib import Path
import json
import struct
import subprocess
import tempfile
import threading
import unittest
from zoneinfo import ZoneInfo

from playwright.sync_api import expect, sync_playwright

from ui_review import review_server


ROOT = Path(__file__).resolve().parents[1]
REVIEW = ROOT / "docs" / "ui-review"


@cache
def committed_at(revision):
    stamp = subprocess.check_output(
        ["git", "show", "-s", "--format=%ct", revision], cwd=ROOT, text=True
    )
    return datetime.fromtimestamp(int(stamp), timezone.utc)


class ReviewTimesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        playwright = sync_playwright().start()
        cls.addClassCleanup(playwright.stop)
        cls.browser = playwright.chromium.launch()
        cls.addClassCleanup(cls.browser.close)

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        server = review_server(0, Path(temp.name) / "test.sqlite3")
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.url = f"http://127.0.0.1:{server.server_port}"

    def test_static_dates_and_newest_first_order(self):
        page = self.browser.new_page(java_script_enabled=False)
        self.addCleanup(page.close)
        for name in ("index.html", "states.html"):
            with self.subTest(page=name):
                page.goto(f"{self.url}/{name}", wait_until="domcontentloaded")
                cards = page.locator("main figure")
                self.assertGreater(cards.count(), 0)
                rows = cards.evaluate_all("""cards => cards.map(card => {
                    const time = card.querySelector('time');
                    return [card.id, card.dataset.commit, time.dateTime, time.textContent,
                            card.querySelector('img').getAttribute('src')];
                })""")
                dates = []
                for slug, revision, instant, fallback, image in rows:
                    at = datetime.fromisoformat(instant)
                    self.assertTrue(instant.endswith("Z"), slug)
                    self.assertEqual(fallback, at.strftime("%b %-d, %Y · %H:%M:%S UTC"), slug)
                    if name == "index.html":
                        self.assertRegex(revision, r"^[0-9a-f]{40}$", slug)
                        self.assertEqual(at, committed_at(revision), slug)
                        snapshot = (REVIEW / image).resolve(strict=True)
                        self.assertNotIn(REVIEW / "states", snapshot.parents, slug)
                    dates.append(at)
                self.assertEqual(dates, sorted(dates, reverse=True))

    def test_dates_follow_the_viewers_time_zone(self):
        for zone in ("America/Chicago", "Asia/Tokyo"):
            page = self.browser.new_page(timezone_id=zone, locale="en-US")
            self.addCleanup(page.close)
            for name in ("index.html", "states.html"):
                with self.subTest(zone=zone, page=name):
                    page.goto(f"{self.url}/{name}", wait_until="domcontentloaded")
                    for instant, label in page.locator("figure time").evaluate_all(
                        "times => times.map(t => [t.dateTime, t.textContent])"
                    ):
                        local = datetime.fromisoformat(instant).astimezone(ZoneInfo(zone))
                        self.assertIn(local.strftime("%b %-d, %Y"), label)
                        self.assertIn(local.strftime("%-I:%M:%S %p"), " ".join(label.split()))
                        self.assertNotEqual(label.split()[-1], "UTC")

    def test_proposal_feedback_in_a_portrait_browser(self):
        page = self.browser.new_page(viewport={"width": 390, "height": 844},
                                      timezone_id="Asia/Tokyo", locale="en-US", has_touch=True, is_mobile=True)
        self.addCleanup(page.close)
        page.goto(self.url, wait_until="domcontentloaded")
        proposals = sorted(json.loads((REVIEW / "proposals.json").read_text()),
                           key=lambda item: (max([item["posted"], *(u["posted"] for u in item.get("updates", []))]), item["posted"]), reverse=True)
        tabs = page.get_by_role("tab")
        expect(tabs).to_have_count(len(proposals))
        self.assertEqual(tabs.all_text_contents(), [item["tab"] for item in proposals])
        for item in proposals:
            self.assertTrue(item["posted"].endswith("Z"))
            tab = page.get_by_role("tab", name=item["tab"], exact=True)
            tab.press("Enter")
            panel = page.get_by_role("tabpanel")
            expect(panel).to_have_id(item["id"])
            expect(panel.get_by_role("heading", level=2)).to_have_text(item["title"])
            local = datetime.fromisoformat(item["posted"]).astimezone(ZoneInfo("Asia/Tokyo"))
            self.assertIn(local.strftime("%-I:%M:%S %p"), " ".join(panel.locator(".proposal-heading time").inner_text().split()))
            images = list(item["images"])
            for update in item.get("updates", []):
                self.assertTrue(update["posted"].endswith("Z"))
                images.extend(update["images"])
            for image in images:
                snapshot = REVIEW / image["src"]
                self.assertEqual(snapshot.parent, REVIEW / "proposals")
                self.assertFalse(snapshot.is_symlink(), image["src"])
                self.assertTrue(snapshot.is_file(), image["src"])
                with snapshot.open("rb") as stream:
                    header = stream.read(24)
                self.assertEqual(header[:8], b"\x89PNG\r\n\x1a\n")
                self.assertEqual(struct.unpack(">II", header[16:24]),
                                 (image.get("width", 780), image.get("height", 1688)))
            self.assertLessEqual(page.locator("html").evaluate("el => el.scrollWidth"), 390)
        panel = page.get_by_role("tabpanel")
        notes = panel.get_by_role("textbox", name="Review notes")
        notes.fill("Please keep this wording.")
        panel.get_by_role("button", name="Save notes").press("Enter")
        expect(panel.get_by_role("status")).to_have_text("Notes saved.")
        expect(panel.locator(".decision")).to_have_text("Awaiting review")
        panel.get_by_role("button", name="Approve", exact=True).press("Enter")
        expect(tabs).to_have_count(len(proposals) - 1)
        expect(tabs.last).to_be_focused()
        page.reload(wait_until="domcontentloaded")
        expect(tabs).to_have_count(len(proposals) - 1)
        page.locator("#reviewed > summary").press("Enter")
        receipt = page.locator("#reviewed-list > details").filter(has_text=proposals[-1]["title"])
        receipt.locator("summary").press("Enter")
        panel = receipt.locator("article")
        notes = panel.get_by_role("textbox", name="Review notes")
        expect(notes).to_have_value("Please keep this wording.")
        expect(panel.locator(".decision")).to_have_text("Approved")
        panel.get_by_role("button", name="Decline", exact=True).press("Enter")
        expect(panel.locator(".decision")).to_have_text("Declined")
        expect(tabs).to_have_count(len(proposals) - 1)
        stale = page.request.post(f"{self.url}/api/feedback", data=dict(
            id=proposals[-1]["id"], notes="", decision="approved", version=0))
        self.assertEqual(stale.status, 409)
        saved = page.request.get(f"{self.url}/api/feedback").json()[proposals[-1]["id"]]
        self.assertEqual((saved["decision"], saved["notes"]), ("declined", "Please keep this wording."))
        page.goto(f"{self.url}/#{proposals[-1]['id']}")
        expect(receipt.locator("article")).to_be_visible()
        tabs.last.focus()
        page.keyboard.press("Home")
        expect(tabs.first).to_be_focused()
        expect(page.get_by_role("tabpanel")).to_have_id(proposals[0]["id"])

    def test_another_reviewers_decision_and_the_last_pending_review(self):
        item = json.loads((REVIEW / "proposals.json").read_text())[0]
        page = self.browser.new_page(viewport={"width": 320, "height": 690})
        self.addCleanup(page.close)
        page.route("**/proposals.json", lambda route: route.fulfill(json=[item]))
        page.goto(self.url)
        panel = page.get_by_role("tabpanel")
        notes = panel.get_by_role("textbox", name="Review notes")
        notes.fill("Add more space.")
        saved = page.request.post(f"{self.url}/api/feedback", data={
            "id": item["id"], "decision": "declined", "notes": "Please revise.", "version": 0})
        self.assertEqual(saved.status, 200)
        page.evaluate("loadReview()")
        expect(page.get_by_role("tab")).to_have_count(0)
        expect(page.locator("#review-empty")).to_be_visible()
        draft = page.locator("#reviewed-list textarea")
        expect(draft).to_be_focused()
        expect(draft).to_have_value("Add more space.")
        page.reload()
        expect(page.locator("#review-empty")).to_be_visible()
        expect(page.get_by_role("tab")).to_have_count(0)

    def test_portrait_screenshots_are_readable_and_keyboard_reachable(self):
        proposals = json.loads((REVIEW / "proposals.json").read_text())
        proposal = next(item for item in proposals if len(item["images"]) > 1)
        for width in (320, 390):
            with self.subTest(width=width):
                page = self.browser.new_page(viewport={"width": width, "height": 844}, is_mobile=True)
                self.addCleanup(page.close)
                page.goto(f"{self.url}/#{proposal['id']}", wait_until="domcontentloaded")
                panel = page.get_by_role("tabpanel", name=proposal["tab"], exact=True)
                links = panel.locator(":scope > .captures a")
                expect(links).to_have_count(len(proposal["images"]))
                strip = panel.locator(":scope > .captures")
                frame = strip.bounding_box()
                first, second = links.first.bounding_box(), links.nth(1).bounding_box()
                self.assertGreater(first["width"], frame["width"] * .75)
                self.assertLess(second["x"], frame["x"] + frame["width"])
                self.assertEqual(first["y"], second["y"])
                links.first.focus()
                page.keyboard.press("Tab")
                expect(links.nth(1)).to_be_focused()
                self.assertGreater(strip.evaluate("el => el.scrollLeft"), 0)
                self.assertEqual(page.locator("html").evaluate("el => el.scrollWidth"), width)

    def test_keyboard_transition_recording_plays_in_the_review_panel(self):
        page = self.browser.new_page(viewport={"width": 390, "height": 844}, is_mobile=True)
        self.addCleanup(page.close)
        decline = page.request.post(f"{self.url}/api/feedback", data=dict(
            id="keyboard-resize", notes="Please revise the handoff.", decision="declined", version=0))
        self.assertTrue(decline.ok)
        page.goto(self.url + "/#keyboard-resize", wait_until="domcontentloaded")
        revision = page.locator('#keyboard-resize a[href="#keyboard-resize-fade"]')
        expect(revision).to_be_visible()
        revision.press("Enter")
        panel = page.locator("#keyboard-resize-fade")
        expect(panel.locator(".captures img")).to_have_count(0)
        player = panel.locator("video")
        expect(player).to_be_visible()
        self.assertTrue(player.get_attribute("poster"))
        self.assertTrue(page.request.get(player.evaluate("video => video.poster")).ok)
        self.assertTrue(player.evaluate("video => video.controls && video.playsInline && !video.autoplay"))
        player.evaluate("""video => {
            video.muted = true;
            void video.play();
        }""")
        page.wait_for_function("document.querySelector('#keyboard-resize-fade video').currentTime > .2",
                               polling=100, timeout=90000)
        width, height = player.evaluate("video => [video.videoWidth, video.videoHeight]")
        self.assertGreater(height, width)

    def test_applied_feedback_updates_the_archive_while_preserving_a_draft(self):
        feed = [item for item in json.loads((REVIEW / "proposals.json").read_text()) if item["images"]][:2]
        newer, older = feed
        page = self.browser.new_page(viewport={"width": 390, "height": 844})
        self.addCleanup(page.close)
        page.route("**/proposals.json", lambda route: route.fulfill(json=feed))
        for proposal in feed:
            response = page.request.post(f"{self.url}/api/feedback", data={
                "id": proposal["id"], "decision": "approved", "notes": "", "version": 0,
            })
            self.assertTrue(response.ok)
        page.goto(f"{self.url}/#{older['id']}", wait_until="domcontentloaded")
        article = page.locator("#" + older["id"])
        draft = article.get_by_role("textbox")
        draft.fill("Keep the current padding.")
        update = dict(posted="2030-01-02T12:30:00Z", title="Updated padding",
                      summary="The action keeps a larger touch target.", images=older["images"][:1])
        older.setdefault("updates", []).append(update)
        page.evaluate("loadReview()")
        entry = article.locator(".feedback-update").first
        expect(entry.get_by_role("heading")).to_have_text(update["title"])
        expect(entry.locator("img")).to_have_attribute("alt", update["images"][0]["alt"])
        expect(page.locator("#reviewed-list > details").first).to_have_attribute("data-proposal", older["id"])
        expect(page.get_by_role("tab")).to_have_count(0)
        expect(draft).to_be_focused()
        expect(draft).to_have_value("Keep the current padding.")

    def test_live_publications_in_the_same_second_keep_the_newest_first(self):
        newest, reading = json.loads((REVIEW / "proposals.json").read_text())[:2]
        newest.pop("updates", None)
        reading.pop("updates", None)
        reading["posted"] = newest["posted"]
        feed = [reading]
        page = self.browser.new_page(viewport={"width": 390, "height": 844})
        self.addCleanup(page.close)
        page.route("**/proposals.json", lambda route: route.fulfill(json=feed))
        page.goto(self.url, wait_until="domcontentloaded")
        notes = page.get_by_role("textbox", name="Review notes")
        notes.fill("Keep the label visible.")
        feed.insert(0, newest)
        page.evaluate("loadReview()")
        self.assertEqual(page.get_by_role("tab").all_text_contents(), [newest["tab"], reading["tab"]])
        expect(page.get_by_role("tabpanel")).to_have_id(reading["id"])
        expect(notes).to_be_focused()
        expect(notes).to_have_value("Keep the label visible.")


if __name__ == "__main__":
    unittest.main()
