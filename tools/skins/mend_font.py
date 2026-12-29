"""ostry-waski-11 came with a "[" that has lost its serifs. This draws it anew as the mirror of "]"."""
import sys
from pathlib import Path

from fontTools.pens.recordingPen import DecomposingRecordingPen
from fontTools.pens.reverseContourPen import ReverseContourPen
from fontTools.pens.transformPen import TransformPen
from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.ttLib import TTFont

path = Path(sys.argv[1] if len(sys.argv) > 1 else Path(__file__).parents[2] / "skin/assets/fonts/ostry-waski-11.ttf")
font = TTFont(path)
names, glyphs = font.getBestCmap(), font.getGlyphSet()
right, left = names[ord("]")], names[ord("[")]
width = font["hmtx"][right][0]
record, pen = DecomposingRecordingPen(glyphs), TTGlyphPen(None)
glyphs[right].draw(record)
record.replay(TransformPen(ReverseContourPen(pen), (-1, 0, 0, 1, width, 0)))
glyph = pen.glyph()
font["glyf"][left] = glyph
glyph.recalcBounds(font["glyf"])
font["hmtx"][left] = (width, glyph.xMin)
font.save(path)
print(left, width, glyph.xMin, glyph.xMax)
