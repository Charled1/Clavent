"""Enumerate native and Android visual entry points without relying on filename alone."""
from pathlib import Path
import re
import subprocess
import sys

root = Path(__file__).resolve().parents[1]
target = root / "docs" / "blood-grafik-envanteri.md"
files = subprocess.check_output(["git", "ls-files", "-z"], cwd=root).decode().split("\0")
rules = {
    "Çizim": r"\b(?:Canvas|DrawScope|drawBehind|drawWithCache|drawWithContent|drawLine|drawPath|drawArc|drawRect|drawCircle|drawPoints|drawRoundRect|drawIntoCanvas|nativeCanvas)\b",
    "Grafik": r"\b(?:ChartPayload|LightweightCharts|WeekPoint|CandlestickSeries|ChartGeometry|Indicators\.(?:rsi|macd))\b",
    "Hareket": r"\b(?:Animatable|animate\w+AsState|AnimatedVisibility|AnimatedContent|rememberInfiniteTransition|updateTransition|Crossfade|graphicsLayer|animateContentSize)\b",
    "Yerel çizim": r"\b(?:glDraw\w+|glShaderSource|engine\.draw|eglSwapBuffers|GLSurfaceView|RenderEffect|RuntimeShader)\b",
}
# Reviewed by hand: no value is turned into a place here, Android paints or Compose lays out. A new file starts as "İncelenecek".
GROUPS = {
    "Android boyar · sabit işaret, çizgi ya da bölücü": "BubblePanel ChatComposer AgentFace ExamGrid WatchPage LiveDockUi MatchPage CoffeeUi ChecklistPreview "
    "DrawerOrbit WorkNowView TourLight HomeHero NightParts Connections Glass WindowNight WordSentence VadeliParts GoalsScreen",
    "Compose geçişi · açılma, solma, dönme": "MainActivity BubblePill QuickSheet ChatRow ChatScreen ProviderAddPage AtlasView "
    "ComposerField EmptyChat JobLine JobStepsCard ThreadShell SetupStepCard Components SearchFocus WelcomePages WelcomeScreen",
    "Görsel değil · veri ya da kural hesabı": "ChartTab LessonsChartState Candle CandleHistory ChartInput FuturesTools MarketSnapshot StrategyExpr",
    "Belge ya da video çıktısı · Android boyar": "PdfDocumentRenderer VideoAssembleTool SetOfMarks",
    "Yerel OpenGL köprüsü": "host render",
}
reviewed = {stem: words for words, stems in GROUPS.items() for stem in stems.split()}
rows = []
for name in sorted(files):
    path = root / name
    if "/src/main/" not in name and not name.startswith("native/"):
        continue
    if path.suffix not in {".kt", ".java", ".js", ".html", ".c", ".cpp", ".blood", ".glsl"}:
        continue
    source = path.read_text(encoding="utf-8", errors="replace")
    tags = [key for key, regex in rules.items() if re.search(regex, source)]
    if "beyin_grafik" in source:
        tags.append("JNI")
    if not tags and not re.search(r"Chart|Sparkline|Gauge|Heatmap|Donut|Indicators|Candle|Drawing|Geometry", path.stem):
        continue
    if "beyin_grafik" in source or path.name == "ChartGeometry.kt":
        status = "Blood / JNI"
    elif "import dev.clavent.brain.ChartGeometry.axis" in source or "import dev.clavent.brain.Motion" in source:
        status = "Hesap Blood'da · Android boyar"
    elif re.search(r"ChartGeometry\.(?:scene|indicator)\(", source):
        status = "Blood hesabı ve sahnesi"
    elif path.suffix == ".blood":
        status = "Blood kaynağı"
    else:
        status = reviewed.get(path.stem, "İncelenecek")
    rows.append(f"| [{path.name}](../{name}) | {', '.join(tags) or 'Grafik'} | {status} |")
header = """# Blood grafik ve animasyon envanteri

Bu liste kaynak taramasıdır. Bir dosyada Blood kullanılması bütün ekranın taşındığını göstermez.
Kabul için veri, eksenler, etiketler, çizim, yakınlaştırma, dokunma, erişilebilirlik ve kare süresi ayrı sınanır.
Mum grafiği, RSI, MACD, EMA ve ATR Blood'dadır (ADR-0130); değerin yeri ve hareketin hesabı da Blood'dadır (ADR-0133). Android çizim katmanı ve yerel OpenGL köprüsü ayrı izlenir.
Statik resimler ve XML kaynakları tarama dışındadır. Yeni girişleri görmek için `python scripts/graphics-inventory.py --check` çalıştır.

"""
report = header + f"{len(rows)} kaynak dosyası\n\n| Dosya | Kapsam | Durum |\n|---|---|---|\n" + "\n".join(rows) + "\n"
if "--check" in sys.argv:
    if not target.exists() or target.read_text(encoding="utf-8") != report:
        sys.exit("Run python scripts/graphics-inventory.py and review the changes.")
else:
    target.write_text(report, encoding="utf-8")
print(len(rows), "files")
