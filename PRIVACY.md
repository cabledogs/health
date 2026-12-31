# MacroTrack privacy policy

Last updated: December 30, 2026

MacroTrack is a food, exercise and weight tracker. It has no ads, sells nothing, and its maker doesn't collect your diary. This page says what the app keeps, what leaves your phone, and why.

## What stays on your phone

Your food diary, goals, age, height, sex, weight, exercise, fasts, saved foods, meal plans and foods you avoid are stored on your phone. If your phone's own backup is on, they're part of that backup, which Google or your phone's maker runs. The sign-in for your home server is left out of the backup. You can also save a backup file yourself; it goes only where you choose to put it.

## Health Connect

If you connect it, MacroTrack reads **exercise, active calories burned, steps and weight** from Health Connect to fill in your exercise and weight log and work out your calorie goal.

- This data stays on your phone and in its backup. It isn't sent to a home server or to anyone else, and isn't used for ads.
- When you look for meals that fit, the calories and macros you have left can be sent, as described below. Exercise and weight affect those numbers, but aren't sent themselves.
- MacroTrack never writes to Health Connect. You can disconnect it in the app under Goals, or in Health Connect's own settings.

## The camera and microphone

The camera is used for barcodes, food labels and photos of food. Barcodes and text are recognized on your phone. A photo is only sent if you're signed in to a home server and ask for it to be read. Speech is turned into text by your phone's own speech service, under that service's privacy policy.

## What's sent, and to whom

**Food lookups.** The barcode or words you look up go to [Open Food Facts](https://world.openfoodfacts.org/privacy) and, for barcodes, also to the US Department of Agriculture's [FoodData Central](https://fdc.nal.usda.gov/).

**Recipes.** Searching for recipes, or for what to make with what you have, sends your search words to recipe websites, and opening one loads its page and pictures from that site. Those sites, including Google and Allrecipes when you open them in the app, may use cookies under their own policies.

**A home server, only if you sign in to one.** MacroTrack can use a server that a person you know runs at home. That person controls it. It receives, over an encrypted connection:

- your username and password; the password is stored only as a salted hash
- what you type or say about food, food photos, recipes, restaurant names you ask about, and restaurant web pages you choose to have read
- for meal ideas and restaurants: the calories and macros you have left, your diet, and foods you avoid
- recipes and meals you send to friends on that server, and your list of friends

Photos and descriptions are used to answer and aren't saved. Friends' names and what was sent are kept until deleted. The server never receives your diary.

**From the home server.** To answer you, it can pass what you asked, photos included but not your username, to [Google Gemini](https://ai.google.dev/gemini-api/terms), and restaurant or dish names to restaurant websites and [HealthyFastFood](https://healthyfastfood.org). Depending on the owner's Gemini plan, Google may use what it receives to improve its products.

**Google ML Kit**, which reads barcodes and text on your phone, sends Google technical information such as the device model, app version and how well it performed. It doesn't send the pictures. See [ML Kit's data disclosure](https://developers.google.com/ml-kit/android-data-disclosure).

MacroTrack doesn't sell data or share it for advertising.

## Deleting your data

- **On the phone:** delete entries in the app, or uninstall it to delete everything. Backup files you saved stay where you put them. Copies in your phone's backup are managed in your phone's backup settings.
- **On a home server:** ask the person who runs it to remove your account. That deletes your account, friends and what you were sent.

## Children

MacroTrack is meant for adults and isn't directed at children.

## Questions

Ask at [github.com/cabledogs/health/issues](https://github.com/cabledogs/health/issues). That page is public, so don't post personal details. For data on a home server, ask the person who runs it.

If this policy changes, the new version will be posted here with a new date.
