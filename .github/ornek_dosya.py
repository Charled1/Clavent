#!/usr/bin/env python3
"""Deneme için uydurma dosyalar: iki sayfalık PDF, bir Word belgesi, bir not. Kişisel hiçbir şey yok."""
import os, sys, zipfile

d = sys.argv[1]
os.makedirs(d, exist_ok=True)
open(d + "/not.txt", "w").write("Ornek not: saat ucte bulusma.\n")
open(d + "/kapali.bin", "wb").write(bytes([1, 0, 2, 0]) * 64)
with zipfile.ZipFile(d + "/liste.docx", "w") as z:
    z.writestr("word/document.xml", "<w:document><w:p><w:r><w:t>Ornek liste: elma, armut</w:t></w:r></w:p></w:document>")
objs = ["<</Type/Catalog/Pages 2 0 R>>", "<</Type/Pages/Kids[3 0 R 4 0 R]/Count 2>>"]
objs += ["<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 400]/Contents %d 0 R/Resources<</Font<</F 7 0 R>>>>>>" % n for n in (5, 6)]
for t in ("Birinci sayfa", "Ikinci sayfa"):
    s = "BT /F 24 Tf 40 300 Td (%s) Tj ET" % t
    objs.append("<</Length %d>>stream\n%s\nendstream" % (len(s), s))
objs.append("<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>")
out, at = "%PDF-1.4\n", []
for i, o in enumerate(objs, 1):
    at.append(len(out))
    out += "%d 0 obj%s endobj\n" % (i, o)
x = len(out)
out += "xref\n0 %d\n0000000000 65535 f \n" % (len(objs) + 1) + "".join("%010d 00000 n \n" % a for a in at)
out += "trailer<</Size %d/Root 1 0 R>>\nstartxref\n%d\n%%%%EOF" % (len(objs) + 1, x)
open(d + "/iki-sayfa.pdf", "w").write(out)
