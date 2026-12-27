"""Builds core/src/main/resources/foods.tsv from USDA FoodData Central (public domain).
Usage: build_foods.py SURVEY_CSV_DIR SR_LEGACY_CSV_DIR OUT
Columns: kind (F food, R restaurant), name, kcal, carbs, fat, protein per 100 g, portions as label=grams|..."""
import csv, os, sys
from collections import defaultdict

def rows(d, f):
    with open(os.path.join(d, f), encoding="utf-8", newline="") as h:
        yield from csv.DictReader(h)

def load(d, ids, keep):
    foods = {r["fdc_id"]: r["description"] for r in rows(d, "food.csv") if keep(r)}
    nut = defaultdict(dict)
    for r in rows(d, "food_nutrient.csv"):
        if r["fdc_id"] in foods and r["nutrient_id"] in ids:
            nut[r["fdc_id"]][r["nutrient_id"]] = float(r["amount"] or 0)
    por = defaultdict(list)
    for r in sorted(rows(d, "food_portion.csv"), key=lambda r: int(r["seq_num"] or 0)):
        g = float(r["gram_weight"] or 0)
        if r["fdc_id"] in foods and g > 0:
            n = float(r["amount"] or 0)
            label = r["portion_description"] or f"{n:g} {r['modifier'] or 'serving'}"
            por[r["fdc_id"]].append((label, g))
    for i, name in foods.items():
        if all(k in nut[i] for k in ids):
            yield name, [nut[i][k] for k in ids], por[i]

def main(survey, sr, out):
    clean = lambda s: " ".join(s.replace("|", "/").replace("=", " ").split())
    fast = {r["id"] for r in rows(sr, "food_category.csv") if r["description"] in ("Fast Foods", "Restaurant Foods")}
    with open(out, "w", encoding="utf-8") as h:
        for kind, it in (("F", load(survey, ["208", "205", "204", "203"], lambda r: True)),
                         ("R", load(sr, ["1008", "1005", "1004", "1003"], lambda r: r["food_category_id"] in fast))):
            n = 0
            for name, v, p in it:
                n += 1
                print(kind, clean(name), *(f"{x:g}" for x in v), "|".join(f"{clean(l)}={g:g}" for l, g in p), sep="\t", file=h)
            print(kind, n)
main(*sys.argv[1:])
