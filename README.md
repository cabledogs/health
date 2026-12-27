# MacroTrack

Android app for calories, carbs, fat and protein, with exercise tracking and an optional home server for AI.

- `app` Android app (Jetpack Compose, CameraX, ML Kit)
- `core` goal maths, label and speech parsing, food lookups, server client; plain Kotlin
- `server` home server; see `server/README.md`
- `tools/build_foods.py` rebuilds the bundled food list from USDA FoodData Central

Build: open in Android Studio, or `gradle :app:assembleRelease :server:serverJar` (Gradle 8.13+, JDK 17+).
Tests: `gradle test`.

`release.jks` and `keystore.properties` sign the app and are not in this repository; put them in this folder to build an update. Keep them private and backed up: Android only installs an update
over the existing app, keeping its data, when it is signed with the same key.

Restaurant menus come from the [US Restaurant Chains Nutrition dataset](https://caloaiapp.com/coach-score-index) by Snackly, used under
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) with some items removed (`tools/build_restaurants.py`), and from USDA.
Barcode data comes from Open Food Facts (ODbL) and USDA. Exercise estimates use MET values.
