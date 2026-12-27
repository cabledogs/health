"""Builds core/src/main/resources/restaurants.tsv. Run from a folder holding these downloads (needs pdftotext):
  coach-score-items.csv  https://github.com/liadeliyahu11/us-restaurant-nutrition-dataset (Snackly, CC BY 4.0, see README.md)
  gs.pdf                 https://www.goldstarchili.com/pdf/nutrition.pdf
  sky.pdf                https://skylinechili.com/wp-content/uploads/2025/03/21062-SLC-Nutritional-Info-2019.pdf
  frisch.json            Frisch's rows of NYC's MenuStat, https://data.cityofnewyork.us/resource/qgc5-ecnb.json
Columns: chain, item, kcal, carbs, fat, protein per item, then where it's from:
0 collected by hand, 1 the chain's own nutrition guide, or the year of an older guide"""
import csv, json, os, re, subprocess

out, dropped, seen = [], 0, set()
def add(chain, item, kcal, carbs, fat, protein, origin):
    global dropped
    item = re.sub(r"\s+", " ", item).strip()
    # Drops cocktails and entry mistakes, whose calories don't follow from their macros, retail bottles, and items sold in one state only.
    if (chain, item.lower()) in seen or abs(4 * protein + 4 * carbs + 9 * fat - kcal) > max(60, .25 * kcal) or kcal < 5 or re.search(r"\((HI|PR|UT|NC)\)|bottle|crate", item, re.I):
        dropped += 1
        return
    seen.add((chain, item.lower()))
    out.append("\t".join([chain, item, *(f"{v:g}" for v in (kcal, carbs, fat, protein)), str(origin)]))

for r in csv.DictReader(open("coach-score-items.csv", encoding="utf-8")):
    add(re.sub(r"\s+", " ", r["chain"]).strip(), r["item"], *(float(r[k]) for k in ("calories", "carbs_g", "fat_g", "protein_g")), 1 if r["source"] == "official" else 0)

def table(pdf, columns, picks, skip):
    """Rows of a nutrition table with the section each is in."""
    number, section = r"(?:< ?)?\d+(?:\.\d+)?\s*(?:mg|g|%)?", ""
    for line in subprocess.run(["pdftotext", "-layout", pdf, "-"], capture_output=True, text=True, check=True).stdout.splitlines():
        m = re.match(r"\s*(.+?)\s{1,}(" + r"\s+".join([number] * columns) + r"(?:\s+" + number + r")*)\s*$", line)
        if m and not re.search(skip, section, re.I):
            v = [float(x) for x in re.findall(r"\d+(?:\.\d+)?", m[2])]
            yield section, m[1], [v[i] for i in picks]
        elif not m and line.strip():
            name = re.split(r"\s{2,}", line.strip())[0]
            if name not in ("Saturated", "Calories Fat (g)", "Sugars Protein"): section = name

for section, item, v in table("gs.pdf", 10, (0, 6, 1, 9), "DRINKS"):
    veg = "VEGETARIAN" in section and "egetarian" not in item
    add("Gold Star Chili", ("Vegetarian " if veg else "") + item + (" on wheat" if "WHEAT" in section else ""), *v, 1)
for section, item, v in table("sky.pdf", 11, (0, 7, 2, 10), "Beverages"): add("Skyline Chili", item, *v, 2019)
for r in json.load(open("frisch.json")):
    if r["food_category"] not in ("Toppings & Ingredients", "Beverages"):
        add("Frisch's Big Boy", r["item_name"], *(float(r.get(k, 0)) for k in ("calories", "carbohydrates", "total_fat", "protein")), r["year"])

path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../core/src/main/resources/restaurants.tsv")
open(path, "w", encoding="utf-8").write("\n".join(sorted(out)) + "\n")
print(len(out), "items,", dropped, "dropped")
