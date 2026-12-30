# MacroTrack

Android app for calories, carbs, fat and protein, with exercise, workout routines, weight and fasting tracking, week plans with meal prep and groceries, watches and scales through Health Connect, and an optional home server for AI.

- `app` Android app (Jetpack Compose, CameraX, ML Kit)
- `core` goal maths, label and speech parsing, food lookups, server client; plain Kotlin
- `server` home server; see `server/README.md`
- `core/src/main/resources/recipes.txt` the built-in cookbook, one recipe a line; its nutrition comes from the USDA list
- `core/src/main/resources/local_menus.tsv` menus of places that publish no nutrition, written by `tools/build_local_menus.py`, which lists what is on each plate
- `tools/build_foods.py` rebuilds the bundled food list from USDA FoodData Central

Build: open in Android Studio, or `gradle :app:assembleRelease :server:serverJar` (Gradle 8.13+, JDK 17+).
Tests: `gradle test`.

`release.jks` and `keystore.properties` sign the app and are not in this repository; put them in this folder to build an update. Keep them private and backed up: Android only installs an update
over the existing app, keeping its data, when it is signed with the same key.

Restaurant menus come from the [US Restaurant Chains Nutrition dataset](https://caloaiapp.com/coach-score-index) by Snackly, used under
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) with some items removed (`tools/build_restaurants.py`), from the
nutrition guides of Gold Star Chili and Skyline Chili, from [MenuStat](https://data.cityofnewyork.us/d/qgc5-ecnb) (New York City) for Frisch's, and from USDA. The home server also shows
Nutrition data: [HealthyFastFood](https://healthyfastfood.org).
Higher-protein orders (`core/src/main/resources/swaps.txt`) use the nutrition guides of Arby's, Chick-fil-A and Subway, the menus above, and the
chain guides on [Cheat Day Design](https://cheatdaydesign.com/fast-food-calculator/). Each one says where its numbers are from and which are estimated.
Restaurants that don't publish numbers get swaps for their type of food, worked out from USDA's restaurant foods in usual portions.
Valle Escondido's dishes are from its menu on [Allmenus](https://www.allmenus.com/oh/harrison/751047-valle-escondido-mexican-grill-ii/menu/); their numbers are estimates worked out from USDA foods.
Giulietta's dishes and drinks are from its printed menu, estimated the same way.
Barcode data comes from Open Food Facts (ODbL) and USDA. Exercise estimates use MET values.
