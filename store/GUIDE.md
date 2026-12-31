# Putting MacroTrack on Google Play's internal testing track

Up to 100 people you list by email can install it. Nobody can find it by searching. Button names in Play Console change now and then, so look for the nearest match.

## 1. Save a backup on every phone first

The app on Play has a new ID, `cloud.hurm.macrotrack`, because someone else has the first one. Phones treat it as a separate app, so the diary is moved with a backup file.

1. Install `MacroTrack-old-update.apk` over the MacroTrack you have now. It keeps the diary and adds the backup button. The app is then called **MacroTrack (old)**.
2. Open **Goals**, scroll to **Backup** and choose **Save a backup**. Pick a folder such as Downloads.

Keep the old app until step 5 is done. Anything logged in it after the backup isn't in the file, so save a new backup right before you move.

## 2. Create the app

In https://play.google.com/console choose **Create app**. Name: MacroTrack. Package name: `cloud.hurm.macrotrack`. Language: English (United States). Type: App. Free. Turn automatic protection off.

## 3. Upload

1. Open **Test and release > Testing > Internal testing** and choose **Create new release**.
2. If it asks about app signing, let **Google make and keep the key**. That's the normal choice.
3. Add `MacroTrack.aab`. Release notes: `First test release.` Save. Play lists anything it still wants, usually under **Policy and programs > App content**. The answers are below.

Still keep `MacroTrack-signing-key.zip` safe. Play uses that key to check that later uploads come from you.

## 4. Invite people

On the **Testers** tab, make an email list with everyone's Google address and save it. Roll out the release, then copy the **join link** and send it to them. Each person opens it on their phone, accepts, and installs from Play. The first time, it can take a few hours to appear.

## 5. Move the diary

1. Open the new MacroTrack. On the first screen, choose **Restore a backup** and pick the file. It's also under **Setup** on the bottom bar.
2. Check that your days, weight and goals are there.
3. Sign in to the home server again, and connect watches and scales again if you use them.
4. Only then uninstall **MacroTrack (old)**, and delete the backup file.

From then on, updates come from Play. An app file installed by hand won't go over the Play one.

---

# Store listing

**App name:** MacroTrack

**Short description:** Track calories, carbs, fat and protein, at home and when you eat out.

**Full description:**

MacroTrack keeps track of what you eat, how you move and what you weigh.

- Scan a barcode or a nutrition label, search for a food, or type what you had
- Get a daily goal from your height, weight, age and goal weight
- See restaurant meals that fit what you have left, and ways to order more protein for fewer calories
- Plan a week of meals with a grocery list and prep steps
- Say what you have, and get recipes from popular recipe sites that use it
- Tap once to add the things you have all the time
- Log exercise, workouts, weight and fasts
- Read workouts, steps and weight from Health Connect, if you choose to

Your diary stays on your phone. There are no ads.

Some features, such as reading photos of food, need a home server run by you or someone you know.

Restaurant numbers can be estimates, and the app says when they are. Goals are estimates for healthy adults, not medical advice. Talk to a doctor before changing your diet if you're pregnant, breastfeeding or have a health condition.

**Category:** Health & Fitness. **Contact email:** one you're happy to have shown on Play.

**Pictures:** `icon.png` (app icon), `feature.png` (feature graphic), and the eight numbered phone screenshots.

---

# App content answers

**Privacy policy:** https://github.com/cabledogs/health/blob/main/PRIVACY.md

**Ads:** No.

**App access:** Some parts need a sign-in. Make an account just for Google on the server's account page and enter it here, with the note: "On the Setup tab (called Goals before version 1.28), scroll to Home server and sign in. Everything else works without signing in." Remove the account when you no longer need it.

**Target age:** 18 and over. Not appealing to children.

**Content rating:** Category: other app types. No violence, sexual content, gambling or purchases. If asked, say that it mentions alcohol, since restaurant menus list drinks. People can send each other recipes and meals if they have an account on the same home server, so answer yes to users interacting. It doesn't share location.

**Health apps:** Tick **Activity and fitness** and **Nutrition and weight management**. It isn't a medical device.

**Health Connect permissions:** read only.

| Permission | Why |
|---|---|
| Exercise | Adds workouts from a watch to the exercise log, so people don't type them in. |
| Active calories burned | Shows how much each workout burned, which adjusts the calories left for the day. |
| Steps | Shows the day's steps on the exercise screen. |
| Weight | Adds weigh-ins from a scale to the weight chart, which keeps the calorie goal current. |

**Data safety** (Google counts anything sent off the phone as collected, unless it's an exception it lists):

| Data | Collected | Optional | Why |
|---|---|---|---|
| User IDs (home server username) | Yes | Yes | Account management, app functionality |
| Health info (foods described, diet, calories left) | Yes | Yes | App functionality |
| Photos | Yes, used for the answer and not kept | Yes | App functionality |
| Other user content (recipes and meals sent to friends) | Yes | Yes | App functionality |
| In-app searches | Yes | Yes | App functionality |
| Diagnostics, device or other IDs (Google ML Kit) | Yes | No | Analytics |

Encrypted in transit: yes. People can ask for deletion: yes, through whoever runs the server. Sold: no. For "shared", nothing goes to advertisers; answers come from Gemini and the sites named in the privacy policy, at the person's request.
Read Google's explanation next to each question before you submit. You're the one confirming the answers.

**Government, financial, news:** No to each.
