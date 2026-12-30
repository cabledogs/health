# Putting MacroTrack on Google Play's internal testing track

Up to 100 people you list by email can install it. Nobody can find it by searching. Button names in Play Console change now and then, so look for the nearest match.

## 1. Check the app ID

Open https://play.google.com/store/apps/details?id=com.macrotrack.app in a browser. "Not found" is good: the ID looks free. If it shows an app, stop, because MacroTrack needs a different ID first. (Play makes the final check when you upload.)

## 2. Create the app

1. Go to https://play.google.com/console and create a developer account. **Personal** is right for family use. Google checks your ID, which can take a few days.
2. Choose **Create app**. Name: MacroTrack. Language: English (United States). Type: App. Free.

## 3. Use the key the app already has

Do this **before the first release goes out**. It lets Play update the copy that's already on your phones, so nobody loses their diary. If you accept Google's new key instead, everyone has to uninstall first, which deletes the diary on that phone.

1. Open **Test and release > Testing > Internal testing** and choose **Create new release**.
2. Under app signing, choose **Change signing key**, then the option to export and upload a key **from a Java keystore**.
3. Google gives you a file called `encryption_public_key.pem` and a small program, `pepk.jar`. On a computer with Java, put both next to `release.jks` (in MacroTrack-signing-key.zip) and run the command below. It asks for passwords; both are the `password=` line in `keystore.properties`, in the same zip.

```bash
java -jar pepk.jar --keystore=release.jks --alias=macrotrack --output=output.zip --include-cert --rsa-aes-encryption --encryption-key-path=encryption_public_key.pem
```

If Google's page shows a slightly different command, use theirs. Then upload `output.zip`.

## 4. Upload

Add `MacroTrack.aab` to the release. Release notes: `First test release.` Save. Play lists anything it still wants, usually under **Policy and programs > App content**. The answers are below.

## 5. Invite people

On the **Testers** tab, make an email list with everyone's Google address and save it. Roll out the release, then copy the **join link** and send it to them. Each person opens it on their phone, accepts, and installs from Play. The first time, it can take a few hours to appear.

**Check on one phone first.** Install from Play over the current app and see that the diary is still there. If Play says the app conflicts with the one installed, stop and don't uninstall: the key from step 3 wasn't used.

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
- Tap once to add the things you have all the time
- Log exercise, workouts, weight and fasts
- Read workouts, steps and weight from Health Connect, if you choose to

Your diary stays on your phone. There are no ads.

Some features, such as reading photos of food, need a home server run by you or someone you know.

Restaurant numbers can be estimates, and the app says when they are. Goals are estimates for healthy adults, not medical advice. Talk to a doctor before changing your diet if you're pregnant, breastfeeding or have a health condition.

**Category:** Health & Fitness. **Contact email:** one you're happy to have shown on Play.

**Pictures:** `icon.png` (app icon), `feature.png` (feature graphic), and the six numbered phone screenshots.

---

# App content answers

**Privacy policy:** https://github.com/cabledogs/health/blob/main/PRIVACY.md

**Ads:** No.

**App access:** Some parts need a sign-in. Make an account just for Google on the server's account page and enter it here, with the note: "On the Goals tab, scroll to Home server and sign in. Everything else works without signing in." Remove the account when you no longer need it.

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
