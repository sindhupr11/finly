# Finly

A private spending tracker for Android. It reads new SMS from your banks, lets you check and label each transaction, and shows how much of your monthly budget is used. It has no internet permission, so your data stays on your phone.

**Status:** version 0.10, an early version that's still being tested. It has been tested on one phone running Android 16, with messages from two Indian banks.

## Features

- Reads new SMS from your banks and picks out the account, amount, date and a rough name
- Counts no bank message in your budget until you confirm it in the daily review
- Lets you add cash and small spends by hand
- Uses your own labels, with filters by label, name, account, type, budget and dates, and a total of what went out minus what came in
- Keeps transfers between your own accounts out of your spending
- Shows one monthly budget with a coloured meter, and a breakdown by label
- Reminds you every day at 9 pm, or a time you choose
- Keeps encrypted backups on the phone and has an app lock

## How it works

Trackers that try to support every bank can find accounts you don't have and miss real spends. Finly has no banks built in. It imports a **setup file** with your accounts and the rules for reading your banks' messages, and ignores every other sender.

You make that file with [bank-sms-parser](bank-sms-parser/SKILL.md), a skill for AI coding agents such as Claude Code. It guides you through labelling your own messages and testing the rules on months they haven't seen. Message text, names, amounts and account digits are masked before the agent sees anything.

## Getting started

You need:

- a phone with Android 14 or later, with USB debugging turned on
- Java 25
- the Android SDK command-line tools, with `ANDROID_HOME` set to their folder (Android Studio isn't needed)
- Python 3.9 or later and `adb`, to make the setup file

### 1. Make your setup file

Use the `bank-sms-parser` skill in a folder outside this repository. Its last step, `export`, writes `private/app-setup.json`.

That file holds your real account digits, so never share or commit it. Copy it to your phone:

```sh
adb push private/app-setup.json /sdcard/Download/
```

### 2. Build and install Finly

```sh
cd android
./gradlew :app:assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

The release build is signed with your computer's debug key. Keep using the same computer or key, because Android won't install an update signed with a different one.

### 3. Set up the phone

1. Open Finly and choose the setup file. Then delete it from Downloads.
2. Tap **Allow SMS**. If Android blocks this, open the app's info page, tap the three-dot menu, choose **Allow restricted settings**, then try again.
3. Tap **Allow notifications** for the daily reminder.
4. Set the app's battery use to **Unrestricted**, so Android is less likely to stop it in the background.
5. Set a backup password in Settings. Backups are off until you do.

## Privacy

- Finly only receives new SMS. It can't read old ones, and it stores only messages from the banks in your setup file.
- Its data is in private storage that other apps can't open. Android's cloud backup is turned off for it.
- Backups are encrypted with AES-256-GCM, using a key made from your password (PBKDF2, 600,000 rounds). A forgotten password can't be recovered.

## Project layout

| Folder | What's in it |
|---|---|
| `android/engine` | Reads messages, works out the budget and encrypts backups. Plain Kotlin, no Android code. |
| `android/app` | Storage and screens, in Kotlin with Jetpack Compose |
| `bank-sms-parser` | The skill that makes a setup file |

The app was first spelled "Finnly". Its Android ID (`dev.finnly.app`) and some file formats keep that spelling, because changing the ID would make it a different app and existing users would lose their data.

## Tests

```sh
cd android
./gradlew :engine:test
./gradlew :app:connectedDebugAndroidTest   # needs a connected, unlocked phone
```

The phone tests use a separate app called "Finly test", so they don't touch your real data. All sample messages in the tests are made up.

You can also check the app against your own messages. Put `app-setup.json` and `app-tests.json` from the skill in `bank-setup/private/`, which git ignores, and run the engine tests. Without those files, that one test is skipped.

## Known limits

- Banks don't text about every transaction, so some spends need adding by hand.
- Each bank words its messages differently. A message that names your account and an amount but fits no rule goes to the review.
- It reads SMS only, not app notifications or RCS chats.

## Contributing

Never include real bank messages, account digits, UPI IDs, setup files or backups in an issue, pull request or screenshot. Use made-up examples, like the ones in the tests.
