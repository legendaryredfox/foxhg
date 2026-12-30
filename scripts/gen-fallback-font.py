#!/usr/bin/env python3
"""Generate app/src/jvmMain/resources/fonts/foxhg-cjk.otf, the font the app falls back to on a system with no Chinese, Japanese or Korean font.

Usage: python3 -I scripts/gen-fallback-font.py /usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc
Needs fontTools. The source is Noto Sans CJK (SIL Open Font License 1.1, see THIRD_PARTY_NOTICES.md); its simplified Chinese face is cut down
to the characters of GB 2312, the kana, the Hangul syllables of KS X 1001, and every other wide character the app's strings and the game's
character map use. Run it again when CjkFontTest says a character is missing.
"""
import glob
import sys

from fontTools import subset
from fontTools.ttLib import TTCollection

DEST = "app/src/jvmMain/resources/fonts/foxhg-cjk.otf"
FIRST_WIDE = 0x2E80  # the CJK radicals: from here on a Latin font has nothing


def two_byte(codec, first, last):
    """Every character of the rows [first, last] of a 94 x 94 character set."""
    for row in range(first, last + 1):
        for cell in range(0xA1, 0xFF):
            try:
                yield ord(bytes([row, cell]).decode(codec))
            except UnicodeDecodeError:
                pass  # a hole of the table


wanted = set(two_byte("gb2312", 0xB0, 0xF7)) | set(two_byte("euc_kr", 0xB0, 0xC8))
wanted |= set(range(0x3000, 0x3100)) | set(range(0x3131, 0x318F)) | set(range(0xFF01, 0xFFE7))
# conjoining jamo are below FIRST_WIDE and are in the game's character map
sources = glob.glob("app/src/jvmMain/composeResources/*/strings.xml") + glob.glob("core/src/commonMain/kotlin/**/CharmapData.kt", recursive=True)
for path in sources:
    wanted |= {ord(c) for c in open(path, encoding="utf-8").read() if ord(c) >= FIRST_WIDE or 0x1100 <= ord(c) < 0x1200}

faces = {face["name"].getDebugName(1): face for face in TTCollection(sys.argv[1]).fonts}
font = faces["Noto Sans CJK SC"]
options = subset.Options()
options.hinting = False
options.layout_features = []
options.name_IDs = [0, 1, 2, 3, 4, 5, 6, 7, 13, 14]
options.name_languages = [0x409]
options.notdef_outline = True
cut = subset.Subsetter(options)
cut.populate(unicodes=wanted)
cut.subset(font)
font.flavor = None
font.save(DEST)
print(len(font.getBestCmap()), "characters")
