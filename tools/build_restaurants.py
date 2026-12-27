"""Builds core/src/main/resources/restaurants.tsv from coach-score-items.csv in
https://github.com/liadeliyahu11/us-restaurant-nutrition-dataset (Snackly, CC BY 4.0, see README.md).
Usage: python3 tools/build_restaurants.py coach-score-items.csv
Columns: chain, item, kcal, carbs, fat, protein per item, 1 if taken from the chain's own nutrition guide"""
import csv, os, re, sys

out, dropped = [], 0
for r in csv.DictReader(open(sys.argv[1], encoding="utf-8")):
    kcal, carbs, fat, protein = (float(r[k]) for k in ("calories", "carbs_g", "fat_g", "protein_g"))
    # Drops cocktails and entry mistakes, whose calories don't follow from their macros, retail bottles, and items sold in one state only.
    if abs(4 * protein + 4 * carbs + 9 * fat - kcal) > max(60, .25 * kcal) or kcal < 5 or re.search(r"\((HI|PR|UT|NC)\)|bottle", r["item"], re.I):
        dropped += 1
        continue
    clean = lambda s: re.sub(r"\s+", " ", s).strip()
    out.append("\t".join([clean(r["chain"]), clean(r["item"]), *(f"{v:g}" for v in (kcal, carbs, fat, protein)), "1" if r["source"] == "official" else "0"]))
path = os.path.join(os.path.dirname(__file__), "../core/src/main/resources/restaurants.tsv")
open(path, "w", encoding="utf-8").write("\n".join(sorted(out)) + "\n")
print(len(out), "items,", dropped, "dropped")
