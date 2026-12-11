# /// script
# requires-python = ">=3.12"
# dependencies = ["fonttools==4.63.0"]
# ///
"""Regenerate the bundled terminal typefaces from the pinned Nerd Fonts archive."""

import argparse
from hashlib import sha256
from io import BytesIO
import json
from pathlib import Path
import tarfile

from fontTools.pens.recordingPen import DecomposingRecordingPen
from fontTools.subset import Options, Subsetter
from fontTools.ttLib import TTFont


MAIN = Path(__file__).resolve().parents[1] / "app/src/main"


def is_private_use(codepoint):
    return (
        0xE000 <= codepoint <= 0xF8FF
        or 0xF0000 <= codepoint <= 0xFFFFD
        or 0x100000 <= codepoint <= 0x10FFFD
    )


def private_glyphs(font):
    glyphs = font.getGlyphSet()
    result = {}
    for codepoint, name in font.getBestCmap().items():
        if is_private_use(codepoint):
            pen = DecomposingRecordingPen(glyphs)
            glyphs[name].draw(pen)
            result[codepoint] = (pen.value, font["hmtx"][name])
    return result


def save_subset(font, codepoints, family, style, path):
    # Preserve the original TrueType glyph origins and vertical metrics.
    font.recalcBBoxes = False
    options = Options()
    options.layout_features = ["*"]
    options.name_IDs = ["*"]
    options.name_languages = ["*"]
    options.drop_tables += ["PfEd"]
    subsetter = Subsetter(options=options)
    subsetter.populate(unicodes=codepoints)
    subsetter.subset(font)
    full_name = f"{family} {style}"
    names = {
        1: family,
        3: full_name,
        4: full_name,
        6: f"{family.replace(' ', '')}-{style.replace(' ', '')}",
        16: family,
    }
    for record in font["name"].names:
        if record.nameID in names:
            record.string = names[record.nameID]
    font.save(path)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path, help="Pinned JetBrainsMono.tar.xz from NERD_FONTS_SOURCE.json")
    parser.add_argument("--output", type=Path, default=MAIN / "res/font")
    args = parser.parse_args()
    source = json.loads((MAIN / "assets/licenses/NERD_FONTS_SOURCE.json").read_text())
    data = args.archive.read_bytes()
    if sha256(data).hexdigest() != source["release_asset_sha256"]:
        raise SystemExit("Nerd Fonts archive checksum mismatch")
    with tarfile.open(fileobj=BytesIO(data), mode="r:xz") as archive:
        fonts = {}
        for style, entry in source["files"].items():
            with archive.extractfile(entry["archive_path"]) as original:
                data = original.read()
            if len(data) != entry["bytes"] or sha256(data).hexdigest() != entry["sha256"]:
                raise SystemExit(f"Nerd Fonts source checksum mismatch: {style}")
            fonts[style] = data

    icons = private_glyphs(TTFont(BytesIO(fonts["regular"])))
    for style, data in fonts.items():
        if private_glyphs(TTFont(BytesIO(data))) != icons:
            raise SystemExit(f"Private-use glyphs differ from the regular face: {style}")

    args.output.mkdir(parents=True, exist_ok=True)
    for style, data in fonts.items():
        font = TTFont(BytesIO(data), recalcTimestamp=False)
        save_subset(font, font.getBestCmap().keys() - icons.keys(), "Concertina Terminal",
                    style.replace("_", " ").title(), args.output / f"concertina_terminal_{style}.ttf")
    save_subset(TTFont(BytesIO(fonts["regular"]), recalcTimestamp=False), icons.keys(),
                "Concertina Terminal Icons", "Regular", args.output / "concertina_terminal_icons.ttf")


if __name__ == "__main__":
    main()
