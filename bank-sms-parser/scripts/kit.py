#!/usr/bin/env python3
"""Bank SMS parser kit. Standard library only, no network access.

Everything this prints is safe for an AI agent to see: sender codes, counts, dates, rule names
and masked shapes. Message text, amounts, names and account digits stay in ./private/ and in the
offline pages, which only the person should open.

Run from the project folder:
  kit.py init                          create config.json and private/
  kit.py pull 2026-12 [--also NUMBER]  read one month of received SMS over USB
  kit.py senders                       sender codes and counts
  kit.py prune                         delete stored messages that aren't from the chosen banks
  kit.py accounts                      account aliases (A1, A2...) without the digits
  kit.py page label|verify|details MONTH   build an offline page for the person
  kit.py import-labels FILE            load the file a page saved
  kit.py shapes [--month M] [--label L] [--limit N]   masked message shapes
  kit.py score [MONTH]                 rules compared with labels, mistakes shown as shapes
  kit.py balances                      check amounts against the balances in the messages
  kit.py export                        write the setup file and test cases an app needs, into private/
  kit.py clean                         delete the offline pages
"""
import argparse, collections, itertools, json, os, re, sqlite3, subprocess, sys
from datetime import date, datetime, timedelta
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = Path.cwd()
PRIV, CONF = ROOT / "private", ROOT / "config.json"
TYPES = ["Spend", "Money in", "Not a transaction"]
NONE = TYPES[2]
MON = "jan feb mar apr may jun jul aug sep oct nov dec".split()

# Only these words are ever shown. Anything else is masked, so an unusual name can't slip through.
SAFE = set("""a an the is was has have been be will not no to from for by with on at in of and or if you your using via
this that it as are dear customer user account accounts acct ac a c bank credit debit card cards credited debited
spent sent received paid pay payment payments purchase upi neft imps rtgs nach ach atm pos emi autopay mandate wire
bill due total minimum amount amt balance bal avl avail available limit ref refno reference rrn txn transaction
transactions reversed reversal refund refunded failed declined unsuccessful successful successfully processed
towards deposit deposited withdrawn withdrawal cash transfer transferred linked call sms block dispute info fee fees
charge charges charged interest salary dt date time otp code expires valid request requested upcoming scheduled
standing instruction statement generated ending ended used made done savings current rs inr usd eur gbp""".split())


def die(msg):
    sys.exit("Error: " + msg)


def config():
    if not CONF.exists(): die("no config.json here. Run 'kit.py init' in the project folder first.")
    try: return json.loads(CONF.read_text(encoding="utf-8"))
    except json.JSONDecodeError as e: die(f"config.json isn't valid JSON (line {e.lineno}).")


def db():
    if not PRIV.exists(): die("no private/ folder here. Run 'kit.py init' first.")
    c = sqlite3.connect(PRIV / "sms.db")
    c.execute("""CREATE TABLE IF NOT EXISTS messages (id TEXT PRIMARY KEY, month TEXT, n INTEGER, received_at TEXT,
                 sender TEXT, code TEXT, body TEXT, label TEXT)""")
    c.execute("CREATE TABLE IF NOT EXISTS aliases (alias TEXT PRIMARY KEY, code TEXT, digits TEXT, UNIQUE(code, digits))")
    c.row_factory = sqlite3.Row
    return c


def squash(t): return re.sub(r"\s+", " ", t).strip()


def code_of(sender):
    """AX-MYBANK-S and VM-MYBANK-T are the same bank, so only the middle part counts."""
    m = re.fullmatch(r"[A-Za-z]{2}-(.+?)(?:-[A-Za-z])?", sender)
    return (m[1] if m else sender).upper()


def month_arg(s):
    if not re.fullmatch(r"\d{4}-(0[1-9]|1[0-2])", s): raise argparse.ArgumentTypeError("use YYYY-MM, such as 2026-12")
    return s


def bank_rows(c, cfg, month=None):
    banks = cfg.get("banks", {})
    if not banks: die("no banks in config.json yet. Ask the person which sender codes are their banks.")
    q = f"SELECT * FROM messages WHERE code IN ({','.join('?' * len(banks))})"
    a = [b.upper() for b in banks]
    if month: q += " AND month=?"; a.append(month)
    return c.execute(q + " ORDER BY month, n", a).fetchall()


# ---------- account aliases ----------
ACCT = re.compile(r"(?:(?<![A-Za-z0-9])[xX*•]+[-\s]*|\b(?:ending|ends)(?:\s+(?:with|in))?\s+|"
                  r"\b(?:a/?c|acct|account|card)(?:\s+no\.?)?\s+)(\d{3,18})(?!\d)", re.I)


def aliases(c, cfg):
    """Give each account number a stable alias. The digits never leave private/."""
    seen = collections.Counter((r["code"], m[1]) for r in bank_rows(c, cfg) for m in ACCT.finditer(squash(r["body"])))
    have = {(r["code"], r["digits"]) for r in c.execute("SELECT * FROM aliases")}
    n = len(have)
    with c:
        for key, _ in sorted(seen.items(), key=lambda kv: (-kv[1], kv[0])):
            if key not in have:
                n += 1
                c.execute("INSERT INTO aliases VALUES (?,?,?)", (f"A{n}", *key))
    return {r["alias"]: (r["code"], r["digits"]) for r in c.execute("SELECT * FROM aliases")}, seen


# ---------- amounts and dates ----------
class Reader:
    def __init__(self, cfg):
        cur = sorted(cfg.get("currency") or ["Rs", "INR", "₹"], key=len, reverse=True)
        self.dec = cfg.get("decimal", ".")
        self.minor = int(cfg.get("minor_digits", 2))
        thou = "." if self.dec == "," else ","
        cu = "|".join((r"(?<![A-Za-z])" if x[0].isalpha() else "") + re.escape(x) + (r"\.?" if x[-1].isalpha() else "") for x in cur)
        self.num = rf"\d[\d{re.escape(thou)}]*(?:{re.escape(self.dec)}\d+)?"
        after = "|".join(re.escape(x) for x in cur)
        self.amt = rf"(?:(?:{cu})\s*{self.num}|\b{self.num}\s*(?:{after})(?![A-Za-z]))" if cfg.get("currency_after") else rf"(?:{cu})\s*{self.num}"
        mon = "|".join(MON)
        self.date = (rf"(?<!\d)(?:\d{{1,2}}[-/ ]?(?:{mon})[a-z]*[-/ ,]*(?:\d{{4}}|\d{{2}})|\d{{4}}-\d{{2}}-\d{{2}}|"
                     rf"\d{{1,2}}([-/.])\d{{1,2}}\1(?:\d{{4}}|\d{{2}}))(?!\d)")
        self.date_nc = self.date.replace(r"([-/.])", "[-/.]").replace(r"\1", "[-/.]")
        self.day_first = cfg.get("day_first", True)

    def money(self, s):
        """Whole minor units (paise, cents), because decimals lose money when added up."""
        m = re.search(self.num, s)
        if not m: return None
        whole, _, frac = m[0].partition(self.dec)
        return int(re.sub(r"\D", "", whole)) * 10 ** self.minor + int((frac[:self.minor].ljust(self.minor, "0")) or 0)

    def parse_date(self, s):
        try:
            m = re.match(r"(\d{1,2})[-/ ]?([A-Za-z]{3})[a-z]*[-/ ,]*(\d+)", s)
            if m: d, mo, y = int(m[1]), MON.index(m[2].lower()) + 1, int(m[3])
            else:
                p = [int(x) for x in re.split(r"[-/.]", s)]
                y, mo, d = p if len(s.split("-")[0]) == 4 else ((p[2], p[1], p[0]) if self.day_first else (p[2], p[0], p[1]))
            return date(y + 2000 if y < 100 else y, mo, d)
        except (ValueError, IndexError): return None


# ---------- masking ----------
def shape(text, code, al, rd, extra=()):
    """Keep safe words and punctuation. Replace everything else."""
    ok = SAFE | {w.lower() for w in extra}
    t = squash(text)
    slots = []
    def put(tag):
        slots.append(tag); return f"\x00{chr(0xE000 + len(slots) - 1)}\x00"
    t = re.sub(r"[\x00\uE000-\uF8FF]", "", t)
    t = re.sub(r"(?i)\b(?:https?://|www\.)\S+", lambda m: put("<LINK>"), t)
    t = re.sub(r"[\w.\-*]+@[\w.\-]+", lambda m: put("<ID@>"), t)
    by = {d: a for a, (cd, d) in al.items() if cd == code}
    def acct(m):
        k = m.start(1) - m.start(); pre = re.sub(r"[xX*•]+[-\s]*$", "", m[0][:k])
        return pre + put(f"<{by[m[1]]}>") if m[1] in by else m[0]
    t = ACCT.sub(acct, t)
    t = re.sub(rd.amt, lambda m: put("<AMT>"), t, flags=re.I)
    t = re.sub(rd.date, lambda m: put("<DATE>"), t, flags=re.I)
    t = re.sub(r"\b\d{1,2}:\d{2}(?::\d{2})?\b", lambda m: put("<TIME>"), t)
    def tok(m):
        w = m[0]
        if w[0] == "\x00": return slots[ord(w[1]) - 0xE000]
        if w.isdigit(): return "n"
        return w if w.lower() in ok else "_"
    t = re.sub(r"\x00.\x00|[^\W_]+|_+", tok, t)
    t = re.sub(r"[^\x20-\x7E]", "?", t)
    return re.sub(r"_(?:[ .&'*/,-]*_)+", "__", t)


# ---------- rules ----------
class Rules:
    def __init__(self, cfg, al):
        self.cfg, self.rd, self.al = cfg, Reader(cfg), al
        self.rules = []
        for i, r in enumerate(cfg.get("rules", [])):
            name = r.get("name") or f"rule {i + 1}"
            if r.get("type") not in TYPES: die(f"rule '{name}': type must be one of {TYPES}")
            if r.get("account") and r["account"] not in al: die(f"rule '{name}': unknown account {r['account']}")
            self.rules.append({**r, "name": name, "all": [self.rx(p, name) for p in r.get("all", [])],
                               "none": [self.rx(p, name) for p in r.get("none", [])],
                               "amount": self.rx(r["amount"], name) if r.get("amount") else None,
                               "merchant": [self.rx(p, name) for p in r.get("merchant", [])]})
            if not self.rules[-1]["all"]: die(f"rule '{name}' needs at least one pattern in 'all'")
        self.merchant = [self.rx(p, "merchant") for p in cfg.get("merchant", [])]

    def rx(self, p, name):
        for a, (_, d) in self.al.items(): p = p.replace("{" + a + "}", rf"(?:[xX*•]+[-\s]*)?(?<!\d){d}(?!\d)")
        p = p.replace("{AMT}", self.rd.amt).replace("{DATE}", self.rd.date_nc)
        left = re.search(r"\{[A-Z]+\d*\}", p)
        if left: die(f"rule '{name}': unknown placeholder {left[0]}")
        try: return re.compile(p, re.I)
        except re.error as e: die(f"rule '{name}': bad pattern ({e.msg})")

    def read(self, row):
        t = squash(row["body"])
        for r in self.rules:
            if r.get("account") and self.al[r["account"]][0] != row["code"]: continue
            if r.get("bank") and r["bank"].upper() != row["code"]: continue
            if all(p.search(t) for p in r["all"]) and not any(p.search(t) for p in r["none"]):
                out = {"type": r["type"], "rule": r["name"], "account": r.get("account"), "review": bool(r.get("review"))}
                return out if r["type"] == NONE else {**out, **self.details(t, r, row["received_at"])}
        return {"type": NONE, "rule": "no rule matched", "account": None, "review": False}

    def details(self, t, r, at):
        m = r["amount"].search(t) if r["amount"] else re.search(self.rd.amt, t, re.I)
        amount = self.rd.money(m[1] if m and r["amount"] else m[0]) if m else None
        got = date.fromisoformat(at[:10]); when, src = got, "arrival"
        for d in re.finditer(self.rd.date, t, re.I):
            v = self.rd.parse_date(d[0])
            if v and got - timedelta(days=60) <= v <= got + timedelta(days=1): when, src = v, "message"; break
        name = next((squash(m[1]).strip(" .,;-/") for p in r["merchant"] + self.merchant for m in [p.search(t)] if m and m.groups() and m[1]), None)
        return {"amount": amount, "date": when.isoformat(), "date_source": src, "merchant": name}


# ---------- commands ----------
def cmd_init(a):
    os.umask(0o077); PRIV.mkdir(exist_ok=True); PRIV.chmod(0o700)
    (PRIV / ".gitignore").write_text("*\n")
    if not CONF.exists():
        CONF.write_text((HERE.parent / "assets" / "starter-config.json").read_text(encoding="utf-8"), encoding="utf-8")
    db().close(); print("Ready: config.json (safe to share) and private/ (never share).")


def cmd_pull(a):
    cfg, c = config(), db()
    if c.execute("SELECT 1 FROM messages WHERE month=?", (a.month,)).fetchone(): die(f"{a.month} is already stored, so nothing was changed.")
    y, m = map(int, a.month.split("-"))
    s, e = datetime(y, m, 1), datetime(y + m // 12, m % 12 + 1, 1)
    if a.from_file: raw = Path(a.from_file).read_text(encoding="utf-8", errors="replace")
    else:
        w = f"date>={int(s.timestamp() * 1000)} AND date<{int(e.timestamp() * 1000)}"
        try:
            p = subprocess.run(["adb", "shell", f"content query --uri content://sms/inbox --projection address:date:body --where '{w}' --sort 'date ASC'"], capture_output=True)
        except FileNotFoundError: die("adb isn't installed.")
        raw = p.stdout.decode("utf-8", "replace")
        if p.returncode: die("adb couldn't read the phone. Check 'adb devices', and that exactly one phone is connected and unlocked.")
    parts = re.split(r"(?m)^Row: \d+ address=", raw.replace("\r\n", "\n"))[1:]
    if not parts: die("no messages came back. The month may be empty, or the phone may be blocking SMS access over USB.")
    also, banks = {re.sub(r"\D", "", x) for x in a.also}, {b.upper() for b in cfg.get("banks", {})}
    keep, people, bad, other = [], 0, 0, collections.Counter()
    for x in parts:
        g = re.match(r"(.*?), date=(\d+), body=(.*)\Z", x, re.S)
        if not g: bad += 1; continue
        snd, at = g[1], datetime.fromtimestamp(int(g[2]) / 1000)
        if not s <= at < e: continue
        dg = re.sub(r"\D", "", snd)
        if not re.search(r"[A-Za-z]", snd) and len(dg) >= 7 and dg not in also: people += 1; continue
        if banks and code_of(snd) not in banks: other[code_of(snd)] += 1; continue
        keep.append((at.isoformat(timespec="seconds"), snd, code_of(snd), g[3].rstrip("\n")))
    with c:
        for n, r in enumerate(keep): c.execute("INSERT INTO messages VALUES (?,?,?,?,?,?,?,NULL)", (f"{a.month}-{n}", a.month, n, *r))
    print(f"Stored {len(keep)}. Skipped {people} from ordinary phone numbers. Unreadable: {bad}.")
    if other: print("Not stored, not one of the chosen banks:", ", ".join(f"{k} ({n})" for k, n in other.most_common()))


def cmd_senders(a):
    for r in db().execute("SELECT code, COUNT(*) n, SUM(body LIKE '%debited%' OR body LIKE '%credited%' OR body LIKE '%spent%' OR body LIKE '%paid%' OR body LIKE '%purchase%') m FROM messages GROUP BY code ORDER BY n DESC"):
        print(f"{r['n']:5}  {r['code']:16} payment words in {r['m']}")


def cmd_prune(a):
    cfg, c = config(), db(); keep = {r["id"] for r in bank_rows(c, cfg)}
    with c: gone = [c.execute("DELETE FROM messages WHERE id=?", (r["id"],)) for r in c.execute("SELECT id FROM messages").fetchall() if r["id"] not in keep]
    c.execute("VACUUM"); print(f"Deleted {len(gone)} messages from other senders. {len(keep)} bank messages left.")


def cmd_accounts(a):
    cfg, c = config(), db(); al, seen = aliases(c, cfg)
    for k, (cd, d) in al.items(): print(f"{k:4} {cd:16} mentioned {seen[(cd, d)]} times   name: {cfg.get('accounts', {}).get(k, {}).get('name', '-')}")
    print("The label page shows the person which digits each alias stands for.")


def cmd_page(a):
    cfg, c = config(), db(); al, _ = aliases(c, cfg); R = Rules(cfg, al); rows = bank_rows(c, cfg, a.month)
    if not rows: die(f"no bank messages stored for {a.month}.")
    if a.mode != "label" and not R.rules: die("no rules in config.json yet.")
    out = []
    for r in rows:
        x = {k: r[k] for k in ("id", "code", "sender", "received_at", "body", "label")}
        if a.mode != "label": x.update(R.read(r))
        if a.mode == "details" and x["type"] == NONE: continue
        out.append(x)
    names = {k: {"digits": d, "bank": cfg["banks"].get(cd) or cd, "name": cfg.get("accounts", {}).get(k, {}).get("name", "")} for k, (cd, d) in al.items()}
    data = json.dumps({"mode": a.mode, "month": a.month, "minor": R.rd.minor, "accounts": names, "rows": out}, ensure_ascii=False).replace("<", "\\u003c")
    f = PRIV / f"{a.mode}-{a.month}.html"
    f.write_text((HERE.parent / "assets" / "page.html").read_text(encoding="utf-8").replace("__DATA__", data), encoding="utf-8"); f.chmod(0o600)
    print(f"Built {f} with {len(out)} messages. The person should open it; the agent should not read it.")


def cmd_import(a):
    c = db()
    try: L = json.loads(Path(a.file).read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError): die("couldn't read that labels file.")
    ids = {r["id"] for r in c.execute("SELECT id FROM messages")}
    if not isinstance(L, dict) or any(k not in ids or v not in TYPES for k, v in L.items()): die("that file doesn't match the stored messages, so nothing was changed.")
    with c:
        for k, v in L.items(): c.execute("UPDATE messages SET label=? WHERE id=?", (v, k))
    print(f"Loaded {len(L)} labels:", dict(collections.Counter(L.values())))


def cmd_shapes(a):
    cfg, c = config(), db(); al, _ = aliases(c, cfg); rd = Reader(cfg); g = collections.Counter()
    for r in bank_rows(c, cfg, a.month):
        if a.label and r["label"] != a.label: continue
        g[(r["code"], r["label"] or "unlabelled", shape(r["body"], r["code"], al, rd, cfg.get("safe_words", [])))] += 1
    for (cd, l, s), n in g.most_common(a.limit): print(f"{n:4}  {cd} | {l}\n      {s}")
    print(f"{min(a.limit, len(g))} of {len(g)} shapes shown. _ is a hidden word, __ several, n a number.")


def cmd_score(a):
    cfg, c = config(), db(); al, _ = aliases(c, cfg); R = Rules(cfg, al); rows = bank_rows(c, cfg, a.month)
    res = [(r, R.read(r)) for r in rows]
    for m in sorted({r["month"] for r in rows}):
        L = [(r, x) for r, x in res if r["month"] == m and r["label"]]; ok = sum(r["label"] == x["type"] for r, x in L)
        print(f"{m}: {ok} of {len(L)} correct" + (f" ({100 * ok / len(L):.1f}%)" if L else "") + f", {sum(r['month'] == m for r in rows) - len(L)} not labelled")
    print("\nBy rule:")
    for (n, t, v), k in sorted(collections.Counter((x["rule"], x["type"], x["review"]) for _, x in res).items(), key=lambda z: -z[1]): print(f"{k:5}  {t:18} {n}{'  [send to review]' if v else ''}")
    tx = [x for _, x in res if x["type"] != NONE]
    print(f"\nTransactions: {len(tx)}. Without amount: {sum(x['amount'] is None for x in tx)}. Date from message: {sum(x['date_source'] == 'message' for x in tx)}. With merchant: {sum(bool(x['merchant']) for x in tx)}.")
    W = [(r, x) for r, x in res if r["label"] and r["label"] != x["type"]]
    if W: print("\nMistakes:")
    for r, x in W: print(f"  {r['id']}  person: {r['label']} | rules: {x['type']} ({x['rule']})\n      {shape(r['body'], r['code'], al, R.rd, cfg.get('safe_words', []))}")


def cmd_balances(a):
    cfg, c = config(), db(); al, _ = aliases(c, cfg); R = Rules(cfg, al); rows = bank_rows(c, cfg)
    for k, info in cfg.get("accounts", {}).items():
        if not info.get("balance"): continue
        rx = R.rx(info["balance"], f"balance of {k}"); X = []
        for r in rows:
            x = R.read(r)
            if x["account"] != k or x["type"] == NONE or x["amount"] is None: continue
            m = rx.search(squash(r["body"]))
            X.append((r["id"], r["received_at"][:10], x["amount"] * (1 if x["type"] == "Money in" else -1), R.rd.money(m[1]) if m else None))
        def run(seq, p):
            for _, _, d, b in seq:
                p += d
                if b is not None:
                    if p != b: return None
            return p
        i = next((i for i, x in enumerate(X) if x[3] is not None), None)
        if i is None: print(f"{k}: no balances found"); continue
        p, i, ok, swapped, odd = X[i][3], i + 1, 0, 0, []
        while i < len(X):
            for n in (1, 2, 3, 4):
                w = X[i:i + n]
                q = next((v for z in itertools.permutations(w) for v in [run(z, p)] if v is not None), None) if len(w) == n else None
                if q is not None: p = q; ok += n if n == 1 and X[i][3] is not None else 0; swapped += n if n > 1 else 0; i += n; break
            else:
                odd.append((X[i][0], X[i][1], "less" if X[i][3] < p + X[i][2] else "more")); p = X[i][3]; i += 1
        print(f"{k}: adds up {ok}, adds up after reordering {swapped}, no balance shown {sum(x[3] is None for x in X)}, unexplained {len(odd)}")
        for o in odd: print(f"   {o[0]} on {o[1]}: {o[2]} money than expected")


def cmd_export(a):
    """The app needs the real digits, so this file stays in private/ and goes straight to the person's phone."""
    cfg, c = config(), db(); al, _ = aliases(c, cfg); R = Rules(cfg, al); acc = cfg.get("accounts", {})
    if not R.rules: die("no rules in config.json yet.")
    used = set(re.findall(r"\{(A\d+)\}", json.dumps([cfg.get("rules", []), cfg.get("merchant", [])]))) | {r["account"] for r in cfg["rules"] if r.get("account")}
    if used - set(acc): die(f"give these accounts a name in config.json first: {', '.join(sorted(used - set(acc)))}")
    if set(acc) - set(al): die(f"config.json names accounts that aren't in the messages: {', '.join(sorted(set(acc) - set(al)))}")
    keys = ("currency", "currency_after", "decimal", "minor_digits", "day_first")
    out = {"format": "bank-sms-setup", "version": 1, **{k: cfg[k] for k in keys if k in cfg}, "banks": {k.upper(): v for k, v in cfg["banks"].items()},
           "accounts": {k: {"name": v.get("name") or k, "bank": al[k][0], "digits": al[k][1], **({"balance": v["balance"]} if v.get("balance") else {})} for k, v in acc.items()},
           "rules": cfg["rules"], "merchant": cfg.get("merchant", [])}
    tests = [{"id": r["id"], "sender": r["sender"], "received_at": r["received_at"], "body": r["body"], "expected": R.read(r)} for r in bank_rows(c, cfg)]
    for name, data in (("app-setup.json", out), ("app-tests.json", tests)):
        f = PRIV / name; f.write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding="utf-8"); f.chmod(0o600)
    print(f"Wrote private/app-setup.json ({len(acc)} accounts, {len(cfg['rules'])} rules) and private/app-tests.json ({len(tests)} messages). Both are private.")


def cmd_clean(a):
    n = 0
    for f in PRIV.glob("*.html"): f.unlink(); n += 1
    print(f"Deleted {n} pages. The messages and labels are still in private/sms.db.")


def main():
    P = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter); S = P.add_subparsers(dest="cmd", required=True)
    def add(n, f, *args):
        p = S.add_parser(n); p.set_defaults(f=f)
        for x, kw in args: p.add_argument(x, **kw)
    M = ("month", {"type": month_arg})
    add("init", cmd_init); add("senders", cmd_senders); add("prune", cmd_prune); add("accounts", cmd_accounts); add("balances", cmd_balances); add("export", cmd_export); add("clean", cmd_clean)
    add("pull", cmd_pull, M, ("--also", {"action": "append", "default": [], "help": "a bank that texts from an ordinary number"}), ("--from-file", {"help": "saved adb output, for testing"}))
    add("page", cmd_page, ("mode", {"choices": ["label", "verify", "details"]}), M)
    add("import-labels", cmd_import, ("file", {}))
    add("shapes", cmd_shapes, ("--month", {"type": month_arg}), ("--label", {"choices": TYPES}), ("--limit", {"type": int, "default": 60}))
    add("score", cmd_score, ("month", {"type": month_arg, "nargs": "?"}))
    a = P.parse_args(); a.f(a)


if __name__ == "__main__":
    main()
