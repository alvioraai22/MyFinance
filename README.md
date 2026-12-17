# MyFinance

MyFinance is an offline-first Android app for personal income, spending, debts, bills, budgets, and savings. Money is stored in minor units (pence or cents). Totals are calculated in the app, not by an AI model.

## Requirements

- JDK 17
- Android SDK 35, build tools 35.0.0
- Android Studio Ladybug or newer, or the Android command-line tools

The project uses the Gradle wrapper (`gradlew`). You do not need a separate Gradle install.

## Run the app

1. Install [Android Studio](https://developer.android.com/studio) or the command-line SDK.
2. If `local.properties` does not exist, create it in the project root:

```properties
sdk.dir=C:\\Users\\YOU\\AppData\\Local\\Android\\Sdk
```

Use the real SDK path. Forward slashes also work: `sdk.dir=C:/Users/YOU/AppData/Local/Android/Sdk`.

3. Open the `MyFinance` folder in Android Studio and let it sync.
4. Run the `app` configuration on an emulator or a device with Android 8.0 (API 26) or newer.

From a terminal, with `JAVA_HOME` pointing at JDK 17:

```bat
gradlew.bat :app:installDebug
```

The first launch adds labelled sample records when the database is empty. Remove them in Settings before treating the totals as your own.

## iOS

The iPhone app is a separate project in `ios/MyFinance.xcodeproj`. It does not share the Android database. Records stay on the iPhone, inside the app.

You need a Mac with Xcode 16 or newer. This Windows PC cannot compile or run an iPhone app.

1. Copy the `MyFinance` folder to the Mac, or open the same folder if it is already there.
2. Open `ios/MyFinance.xcodeproj` in Xcode.
3. Choose an iPhone simulator, or connect an iPhone and select your development team under Signing & Capabilities.
4. Press Run.

The iPhone app includes the dashboard, one-time and monthly expenses, monthly income, debts, and marking a payment as paid. Monthly subscriptions are added on the same date each month and stay unpaid until you mark them paid.

On a Mac you can run the calculation tests with Product, Test. They check the same money and cash-flow examples as the Android tests.

The iPhone version does not yet include bills, budgets, savings goals, PDF export, the biometric lock, or the assistant. Those remain in the Android app.

## Desktop

The Windows app is the `desktop` module. It uses the same calculation rules as the Android app, in `finance-core`. Its database is a separate SQLite file on this PC. It does not read the phone database, and it is not encrypted with the phone's SQLCipher key.

JDK 17 is enough. You do not need the Android SDK to compile or run the desktop app, but opening the whole Gradle project still configures the Android module.

```bat
gradlew.bat :desktop:run
```

The first launch adds the same labelled sample records when the file is empty. Remove them in Settings before treating the totals as your own.

The database file is:

`%APPDATA%\MyFinance\myfinance.db`

CSV export from Reports is written to `Documents\MyFinance`.

To build an installer:

```bat
gradlew.bat :desktop:packageExe
```

The `.exe` is under `desktop\build\compose\binaries\main\exe`. An MSI is `gradlew.bat :desktop:packageMsi` and needs the WiX toolset.

## Tests

Financial rules live in the `finance-core` module and do not need a device:

```bat
gradlew.bat :finance-core:test
```

The report is written to `finance-core/build/reports/tests/test/index.html`.

The tests cover cash flow, expected versus received income, debt double-counting, interest, overpayments, avalanche and snowball ordering, budgets, bills, and the assistant's use of recorded figures.

## Debug APK

```bat
gradlew.bat :app:assembleDebug
```

The APK is:

`app/build/outputs/apk/debug/app-debug.apk`

Install it with:

```bat
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

The debug build is signed with the automatic debug keystore.

## Release Android App Bundle

Create a keystore once. Do not commit it.

```bat
keytool -genkeypair -v -keystore myfinance-release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias myfinance
```

Create `keystore.properties` in the project root:

```properties
storeFile=myfinance-release.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=myfinance
keyPassword=YOUR_KEY_PASSWORD
```

`keystore.properties` and `*.jks` are gitignored.

Then build the bundle:

```bat
gradlew.bat :app:bundleRelease
```

The bundle is:

`app/build/outputs/bundle/release/app-release.aab`

Upload that file in Play Console. If `keystore.properties` is missing, the release bundle is unsigned and Play Console will reject it.

## What the totals mean

Monthly cash flow is:

**income received − living expenses paid − debt repayments paid**

- Expected income is excluded until you mark it received.
- Unpaid bills are not spending yet. They appear as upcoming commitments.
- A repayment recorded in Debts is not added again as a living expense.
- The Debt repayments category cannot be used on an expense. That avoids counting the same payment twice.
- Savings contributions are not expenses and are not assumed to happen just because cash flow is positive.
- An overpayment cannot take a debt below zero. You choose whether to record the extra separately or reduce the payment to the payoff amount.
- Recorded interest uses simple actual/365 day count unless you enter principal and interest yourself.
- Debt-free dates use a monthly estimate: balance × APR / 12, interest before principal, minimums first, then extra money on one debt. If the payment does not cover minimums or does not reduce the debt, no debt-free date is shown.

## Privacy

- The database is encrypted with SQLCipher. The key is random and stored in encrypted preferences on the device.
- Optional biometric or device-PIN lock is an app lock. It is not the database key, so bill reminders can still run.
- Automatic cloud backup of the database is disabled.
- The app does not ask for banking passwords, card PINs, or one-time codes, and it does not connect to a bank.
- CSV and PDF export is started by you and shared through the Android share sheet.
- An optional HTTPS AI endpoint only rewrites an answer the app has already calculated. Leave it blank to stay fully offline.

## Features

- Dashboard for the selected month: income, living expenses, debt repayments, cash flow, outstanding debt, savings, upcoming bills, budget alerts
- Income and expenses with add, edit, delete, search, month filter, categories, and recurring projection
- Expected versus received income
- Year report with 12-month chart, actual versus projected amounts, best and worst complete months, and comparison with the previous year
- Debts, repayment history, interest, excess handling, and balance corrections
- Avalanche, snowball, due-date, and priority plans, with the trade-offs written out from your rates and balances
- Bills you can mark paid, partially paid, postponed, or cancelled, updating the linked expense or repayment once
- Category budgets and a separate debt-repayment budget
- Savings goals, including one emergency fund, contributions, and withdrawals
- Local assistant that answers from recorded data
- CSV zip and PDF export for a date range
- Light, dark, and system themes
- Sample data that is labelled and removable
- Delete-all for the financial records on this device

## Limitations

- There is no bank or card connection.
- One display currency is used at a time (GBP, USD, or EUR). Changing it does not convert historical amounts.
- The day-count used when you record a payment and the monthly formula used for forecasts are both documented in the plan screen. They can differ by a small rounding amount.
- Reminders are scheduled with WorkManager, so Android may defer them. They are not exact-time alarms.
- The optional cloud model is only a wording pass. If it is not configured, or the request fails, the calculated answer remains.
- Clearing app storage deletes the encrypted database. Export a CSV first if you need a copy.
- Release builds are not minified. That keeps Room and SQLCipher predictable; it makes the release bundle larger.
