import csv, random
HR, MI = 22.0, 1.20  # targets
F = ("pay", "mi", "min", "stops")

def verdict(p, mi, m):  # same tiers as OverlayService.evaluate
    w = min(p / (m / 60) / HR, p / mi / MI)
    return "GREAT" if w >= 1.3 else "TAKE IT" if w >= .95 else "BORDERLINE" if w >= .8 else "SKIP"

vals = lambda r, k: [float(r[k + f]) for f in F]
rows = list(csv.DictReader(open("labels.csv")))
pool = [r for r in rows if r["id"] != "nov21"]  # nov21 drove the pay guard, so it is tuning only
random.Random(42).shuffle(pool)
cut = int(len(pool) * .7)
splits = {"tune": pool[:cut] + [r for r in rows if r["id"] == "nov21"], "test": pool[cut:]}

for name, rs in splits.items():
    c = [r for r in rs if r["card"] == "1"]
    t, a = [vals(r, "truth_") for r in c], [vals(r, "app_") for r in c]
    ok = [sum(x[i] == y[i] for x, y in zip(t, a)) for i in range(4)]
    v = sum(verdict(*x[:3]) == r["app_verdict"] for x, r in zip(t, c))
    print(f"{name}: card {len(c)}/{len(rs)} | pay {ok[0]} miles {ok[1]} minutes {ok[2]} stops {ok[3]} "
          f"all four {sum(x == y for x, y in zip(t, a))} | verdict {v}")
print("add-on offers:", sum(r["addon"] == "1" for r in rows),
      "| note missing:", sum("missing" in r["app_note"] for r in rows),
      "| false note:", sum("not an addon" in r["app_note"] for r in rows))

# self-check: the app's own numbers must follow from what it read
for r in rows:
    if r["card"] == "1":
        p, mi, m = vals(r, "app_")[:3]
        assert abs(p / (m / 60) - float(r["app_hr"])) < .011 and abs(p / mi - float(r["app_per_mi"])) < .011, r["id"]
        assert verdict(p, mi, m) == r["app_verdict"], r["id"]
print("self-check passed")
