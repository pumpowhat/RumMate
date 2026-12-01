"""Add a tnum feature to the SIL OFL Be Vietnam Pro Bold face.

Requires fontTools. The original glyphs and default advances are kept unchanged.
Source: https://github.com/google/fonts/blob/5026800714d07231937d92eb4cceabf06e05d74e/ofl/bevietnampro/BeVietnamPro-Bold.ttf

Usage (from android/):
    python tools/add_tabular_figures.py BeVietnamPro-Bold.ttf app/src/main/res/font/be_vietnam_pro_bold.ttf
"""

import sys

from fontTools.otlLib.builder import buildLookup, buildSingleSubstSubtable
from fontTools.ttLib import TTFont
from fontTools.ttLib.tables import otTables
from fontTools.ttLib.tables._g_l_y_f import Glyph, GlyphComponent


def add_tabular_figures(source, destination):
    font = TTFont(source, recalcTimestamp=False)
    cmap = font.getBestCmap()
    figures = [cmap[ord(digit)] for digit in "0123456789"]
    metrics = font["hmtx"].metrics
    advance = max(metrics[figure][0] for figure in figures)
    substitutions = {}

    for figure in figures:
        width, bearing = metrics[figure]
        offset = (advance - width) // 2
        alternate = f"{figure}.tnum"
        component = GlyphComponent()
        component.glyphName = figure
        component.x = offset
        component.y = 0
        component.flags = 0
        glyph = Glyph()
        glyph.numberOfContours = -1
        glyph.components = [component]
        font["glyf"][alternate] = glyph
        metrics[alternate] = (advance, bearing + offset)
        substitutions[figure] = alternate

    font.setGlyphOrder(font["glyf"].glyphOrder)
    layout = font["GSUB"].table
    lookup = layout.LookupList.Lookup
    feature = otTables.Feature()
    feature.FeatureParams = None
    feature.LookupCount = 1
    feature.LookupListIndex = [len(lookup)]
    lookup.append(buildLookup([buildSingleSubstSubtable(substitutions)]))

    record = otTables.FeatureRecord()
    record.FeatureTag = "tnum"
    record.Feature = feature
    feature_records = layout.FeatureList.FeatureRecord
    feature_index = len(feature_records)
    feature_records.append(record)
    for script in layout.ScriptList.ScriptRecord:
        languages = [script.Script.DefaultLangSys, *(language.LangSys for language in script.Script.LangSysRecord)]
        for language in filter(None, languages):
            language.FeatureIndex.append(feature_index)

    names = {
        1: "RumMate Text",
        3: "RumMate Text Bold 1.0",
        4: "RumMate Text Bold",
        6: "RumMateText-Bold",
        16: "RumMate Text",
    }
    for name in font["name"].names:
        if name.nameID in names:
            name.string = names[name.nameID]
    if "DSIG" in font:
        del font["DSIG"]
    font.save(destination)


if __name__ == "__main__":
    add_tabular_figures(*sys.argv[1:])
