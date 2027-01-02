"""Beynin protokol denetimleri. Modelin ve araçların yerini bu dosya tutar: MOTOR=./kabuk python3 deneme/protokol.py"""
import asyncio, json, os, tempfile, time


class Motor:
    async def ac(s, d, model=None, arac=None):
        s.p = await asyncio.create_subprocess_exec(*os.environ["MOTOR"].split(), d, stdin=-1, stdout=-1, limit=1 << 26)
        s.n, s.w, s.ev, s.log, s.model, s.arac = 0, {}, [], [], model, arac
        s.t = asyncio.create_task(s.oku())
        return s

    def yolla(s, m): s.p.stdin.write((json.dumps(m) + "\n").encode())

    async def oku(s):
        while l := await s.p.stdout.readline():
            m = json.loads(l); s.log.append(m)
            if "method" in m and "id" in m: asyncio.create_task(s.yanit(m))
            elif "method" in m:
                if m["method"] == "session/event": s.ev.append(m["params"])
            else: s.w.pop(m["id"]).set_result(m)

    async def yanit(s, m):
        h = s.model if m["method"] == "model/request" else s.arac
        r = h(m["params"]) if h else None
        if asyncio.iscoroutine(r): r = await r
        if r is not None: s.yolla({"jsonrpc": "2.0", "id": m["id"], **(r if "error" in r else {"result": r})})

    async def rq(s, m, **p):
        s.n += 1; f = asyncio.get_running_loop().create_future(); s.w[s.n] = f
        s.yolla({"jsonrpc": "2.0", "id": s.n, "method": m, "params": p}); return await asyncio.wait_for(f, 5)

    async def basla(s, *ad, **ek):
        await s.rq("engine/hello", protocol="1.0")
        for i in ad: await s.rq("session/create", sessionId=i, **ek); await s.rq("session/subscribe", sessionId=i, afterSeq=0)

    async def tur(s, i, m, girdi="x", **ek): return (await s.rq("turn/start", sessionId=i, clientMessageId=m, input=girdi, **ek))["result"]["turnId"]

    def olay(s, i, t): return [x["event"] for x in s.ev if x["sessionId"] == i and x["event"]["type"] == t]

    async def dek(s, i, t, n=1, timeout=5):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if len(e := s.olay(i, t)) >= n: return e[n - 1]
            await asyncio.sleep(.01)
        raise TimeoutError(t)

    def istek(s, m): return [x["params"] for x in s.log if x.get("method") == m]
    async def oldur(s): s.p.kill(); await s.p.wait()


sayac = 0
def ok(ad, c):
    global sayac
    print("GEÇTİ" if c else "KALDI", ad); assert c; sayac += 1

def cagri(id, arac, sinif, kaynak="", **a): return {"callId": id, "tool": arac, "class": sinif, "resource": kaynak, "arguments": a}
def soz(t="", *c, jeton=0): return {"text": t, "calls": list(c), "usage": {"input": jeton, "output": 0}}
def adimlar(*l):
    """Her model isteğine sıradaki cevabı verir."""
    k = list(l); return lambda p: k.pop(0) if k else soz("bitti")
yeni = tempfile.mkdtemp


async def main():
    c = await Motor().ac(yeni())
    ok("el sıkışmadan önce iş yok", (await c.rq("session/create", sessionId="a"))["error"]["data"]["kind"] == "NOT_READY")
    ok("yanlış ana sürüm reddi", (await c.rq("engine/hello", protocol="2.0"))["error"]["data"]["kind"] == "PROTOCOL_MISMATCH"); await c.oldur()

    calisan = []
    birlikte = asyncio.Event()
    async def arac(p):
        calisan.append(("+", p["callId"]))
        # Bir okuma, öteki de başlayana kadar bitmez; yavaş makinede de aynı sonucu verir.
        if {("+", "r1"), ("+", "r2")} <= set(calisan): birlikte.set()
        if p["callId"] != "w1": await asyncio.wait_for(birlikte.wait(), 4)
        await asyncio.sleep(.08); calisan.append(("-", p["callId"])); return {"effect": "NO_CHANGE", "output": "sonuç " + p["callId"]}
    c = await Motor().ac(yeni(), adimlar(soz("bakıyorum", cagri("r1", "sms", "read"), cagri("r2", "takvim", "read"), cagri("w1", "takvim", "write")), soz("tamam")), arac)
    await c.basla("a"); await c.tur("a", "m1", "yarın \"ne\" var\nbak"); e = await c.dek("a", "turn/ended")
    ok("model, araç, model döngüsü biter", e["data"]["reason"] == "completed" and e["data"]["steps"] == 2)
    ok("okumalar birlikte, yazma kaynağında sırasını bekler", set(calisan[:2]) == {("+", "r1"), ("+", "r2")} and calisan.index(("+", "w1")) > calisan.index(("-", "r2")))
    ist = c.istek("model/request"); m0, m1 = ist[0]["messages"], ist[1]["messages"]
    ok("önceki istek yeni isteğin tam başı", m1[:len(m0)] == m0 and m0[0] == {"role": "user", "text": "yarın \"ne\" var\nbak"})
    ok("her işin sonucu modele döner", {x["callId"]: x["text"] for x in m1 if x["role"] == "tool"} == {k: "sonuç " + k for k in ("r1", "r2", "w1")}); await c.oldur()

    d = yeni()
    duzelt = {"steer": {"clientMessageId": "m2", "input": "yeni hedef"}}
    c = await Motor().ac(d, adimlar(soz("", cagri("r", "liste", "read")), duzelt, duzelt, soz("bitti")), arac)
    await c.basla("a")
    tur = await c.tur("a", "m1", "ilk hedef")
    son = await c.dek("a", "turn/ended")
    hedef = {"role": "user", "text": "yeni hedef"}
    istek = c.istek("model/request")
    ok("düzeltme araç sonucundan sonra aynı tura bir kez girer", istek[2]["messages"][-1] == hedef and istek[3]["messages"].count(hedef) == 1 and len(c.olay("a", "turn/steered")) == 1 and son["turnId"] == tur and son["data"]["steps"] == 2)
    await c.oldur()
    c = await Motor().ac(d, adimlar(soz("son")))
    await c.basla("a")
    ayni = await c.rq("turn/start", sessionId="a", clientMessageId="m2", input="yeni hedef")
    await c.tur("a", "m3")
    await c.dek("a", "turn/ended", 2)
    ok("yeniden açılınca düzeltme korunur ve ayrıca çalışmaz", ayni["result"]["duplicate"] and ayni["result"]["turnId"] == tur and c.istek("model/request")[0]["messages"].count(hedef) == 1)
    await c.oldur()
    async def bekle(p): await asyncio.sleep(9)
    c = await Motor().ac(yeni(), bekle); await c.basla("a", "b"); ta, tb = await c.tur("a", "m1"), await c.tur("b", "m1")
    t0 = time.time(); await c.rq("turn/cancel", sessionId="a", turnId=ta); e = await c.dek("a", "turn/ended")
    ok(f"tek sohbet durur ({(time.time() - t0) * 1000:.0f} ms), öteki sürer", e["data"]["reason"] == "cancelled" and not c.olay("b", "turn/ended") and len(c.istek("model/cancel")) == 1)
    t2 = await c.tur("a", "m2"); r = await c.rq("turn/cancel", sessionId="a", turnId=ta)
    ok("geç gelen durdurma yeni turu öldürmez", r["result"]["state"] == "already_ended" and len(c.olay("a", "turn/ended")) == 1)
    ok("aynı mesaj iki kez gelirse tek tur", (await c.rq("turn/start", sessionId="a", clientMessageId="m2", input="x"))["result"] == {"turnId": t2, "duplicate": True})
    ok("tur sürerken ikinci tur açılmaz", (await c.rq("turn/start", sessionId="a", clientMessageId="m3", input="x"))["error"]["data"]["kind"] == "TURN_ACTIVE")
    await c.rq("engine/stopAll"); ok("Hepsini durdur herkesi durdurur", len(c.olay("a", "turn/ended")) == 2 and len(c.olay("b", "turn/ended")) == 1); await c.oldur()

    d = yeni(); hic = lambda p: None
    c = await Motor().ac(d, adimlar(soz("", cagri("w", "bütçe", "write"), cagri("r", "sms", "read"), cagri("w2", "bütçe", "write"))), hic); await c.basla("a"); await c.tur("a", "m1"); await c.dek("a", "call/started", 2)
    gorulen = max(x["event"]["seq"] for x in c.ev); await c.oldur()
    kostu = []; c = await Motor().ac(d, adimlar(soz("devam")), lambda p: kostu.append(p) or {"effect": "CHANGED"}); await c.rq("engine/hello", protocol="1.0"); await c.rq("session/subscribe", sessionId="a", afterSeq=gorulen)
    await c.dek("a", "turn/ended"); etki = {x["data"]["callId"]: x["data"]["effect"] for x in c.olay("a", "call/ended")}
    ok("ölümden sonra: yarım yazma belirsiz, okuma ve başlamamış yazma değişmedi", etki == {"w": "UNKNOWN", "r": "NO_CHANGE", "w2": "NO_CHANGE"})
    ok("yarım iş kendiliğinden yinelenmez", c.olay("a", "turn/ended")[0]["data"]["reason"] == "interrupted" and not kostu)
    s = [x["event"]["seq"] for x in c.ev]; ok("kaçırılan olaylar sırayla ve boşluksuz gelir", s == list(range(gorulen + 1, gorulen + 1 + len(s))))
    ok("yeniden açılıştan sonra aynı mesaj ikinci kez çalışmaz", (await c.rq("turn/start", sessionId="a", clientMessageId="m1", input="x"))["result"]["duplicate"])
    await c.tur("a", "m2", "sürdür"); await c.dek("a", "turn/ended", 2); m = c.istek("model/request")[0]["messages"]
    ok("bağlam günlükten yeniden kurulur, cevapsız iş kalmaz", [x["role"] for x in m] == ["user", "assistant", "tool", "tool", "tool", "user"]); await c.oldur()
    with open(f"{d}/a.jsonl", "ab") as f: f.write(b'{"seq":99,"ty')
    c = await Motor().ac(d); await c.rq("engine/hello", protocol="1.0"); await asyncio.sleep(.1); satir = open(f"{d}/a.jsonl", "rb").read()
    ok("yarım satır kesilir, günlük sağlam kalır", satir.endswith(b"\n") and all(json.loads(x)["seq"] == n + 1 for n, x in enumerate(satir.splitlines()))); await c.oldur()

    acik, en_cok = 0, 0
    hepsi = asyncio.Event()
    async def say(p):
        nonlocal acik, en_cok
        acik += 1
        en_cok = max(en_cok, acik)
        if acik == len(ad): hepsi.set()
        await hepsi.wait()
        acik -= 1
        return soz("ok")
    c = await Motor().ac(yeni(), say); ad = [f"y{i}" for i in range(5)]; await c.basla(*ad, helper=True)
    for x in ad: await c.tur(x, "m1")
    for x in ad: await c.dek(x, "turn/ended")
    ok("alt ajanların hepsi birlikte çalışır, sırada bekleyen yok", en_cok == 5); await c.oldur()

    c = await Motor().ac(yeni(), lambda p: soz("", cagri("k%d" % len(p["messages"]), "sms", "read", n=1)), lambda p: {"effect": "NO_CHANGE", "output": ""}); await c.basla("a"); t = await c.tur("a", "m1")
    await c.dek("a", "call/repeated", 150, timeout=60); kac = [e["data"]["times"] for e in c.olay("a", "call/repeated")]
    ok("aynı işi yineleyen ajan durdurulmaz, her tekrarın kaçıncı olduğu söylenir", kac[:150] == list(range(2, 152)) and not c.olay("a", "turn/ended"))
    await c.rq("engine/stopAll"); e = await c.dek("a", "turn/ended"); n = len(c.istek("model/request")); await asyncio.sleep(.3)
    ok("Durdur sınırsız dönen işi keser, ardından modele gidilmez", e["data"]["reason"] == "cancelled" and e["data"]["steps"] >= 150 and len(c.istek("model/request")) == n); await c.oldur()
    c = await Motor().ac(yeni(), lambda p: soz("", cagri("k", "sms", "read", n=len(p["messages"])), jeton=600), lambda p: {"effect": "NO_CHANGE", "output": ""}); await c.basla("a"); await c.tur("a", "m1", maxTokens=1000)
    e = await c.dek("a", "turn/ended"); ok("jeton sınırı dolunca durur", e["data"]["reason"] == "budget" and e["data"]["tokens"] == 1200); await c.oldur()
    c = await Motor().ac(yeni(), lambda p: {"error": {"code": 1, "message": "kota \"doldu\""}}); await c.basla("a"); await c.tur("a", "m1")
    ok("model cevap vermezse neden söylenir", (await c.dek("a", "turn/ended"))["data"]["message"] == "kota \"doldu\""); await c.oldur()

    d = yeni(); c = await Motor().ac(d, lambda p: soz("özet: üç iş bitti") if p["purpose"] == "summary" else soz("tamam")); await c.basla("a"); await c.tur("a", "m1", "u" * 450000); await c.dek("a", "turn/ended"); await c.tur("a", "m2", "son soru"); await c.dek("a", "turn/ended", 2)
    son = c.istek("model/request")[-1]
    ok("uzayan sohbet özetlenir, son soru kaybolmaz", son["purpose"] == "step" and son["messages"][0]["role"] == "summary" and "son soru" in json.dumps(son["messages"], ensure_ascii=False)); await c.oldur()
    k = iter([{**soz("", cagri("k", "sms", "read"), jeton=1), "raw": {"iz": [1, "ş"]}}, soz("bitti")]); n = [0]
    def agir(p):
        if p["purpose"] == "summary": return soz("özet")
        return next(k)
    c = await Motor().ac(yeni(), agir, lambda p: {"effect": "NO_CHANGE", "output": "z" * 150000 if n[0] else "kısa"}); await c.basla("a"); await c.tur("a", "m1"); await c.dek("a", "turn/ended")
    ok("servisin ham cevabı aynen geri gider", c.istek("model/request")[1]["messages"][1]["raw"] == {"iz": [1, "ş"]}); await c.oldur()
    n[0] = 1; k = iter([{**soz("", cagri("k", "sms", "read")), "raw": {"iz": 1}}, soz("bitti")])
    c = await Motor().ac(yeni(), agir, lambda p: {"effect": "NO_CHANGE", "output": "z" * 150000}); await c.basla("a"); await c.tur("a", "m0", "u" * 300000); await c.dek("a", "turn/ended"); m = c.istek("model/request")[-1]["messages"]
    ok("özetten sonra eski ham cevap işaretlenir", m[0]["role"] == "summary" and all(x.get("old") for x in m if x["role"] == "assistant")); await c.oldur()
    print(sayac, "denetimin hepsi geçti")

asyncio.run(main())
