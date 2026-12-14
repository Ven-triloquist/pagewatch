# PageWatch

Android app (English and Dutch) that checks a web page on a schedule and notifies you when a count on that page meets your condition.

Example: *"check example.com every 15 minutes and tell me when 2 or more are available"*.

## How it works

1. **Describe it** (optional). A rule-based reader (no AI model, [Sentence.kt](app/src/main/java/dev/pagewatch/Sentence.kt)) picks up the web address, the interval ("om de 15 minuten", "every hour") and the condition ("meer dan 2", "2 or more", "at most 5") in English or Dutch.
2. **Open the page** in the app. Close any age checks or cookie banners yourself, then tap **Scan**.
3. **Scan.** [scanner.js](app/src/main/assets/scanner.js) looks for groups of status or label elements, such as `span.status.available` / `span.status.busy`, or a short text repeated on many items. If there is a "next" button it walks the following pages too, so statuses that only show up later (like "Offline") can be picked.
4. **Choose** what to count, the condition (≥ > = ≤ <), how often (15 min to 4 h), and whether to count across all pages.
5. **Background checks** run with WorkManager in an off-screen WebView: load the page, wait until the list stops changing, count, tap "next", and stop at the first page that has only the "end" status (such as Offline), or none of the known statuses.
6. **Notification** when the condition becomes true, optionally also when it stops being true. After 3 failed checks in a row you get a separate notification.

Everything runs on the phone. Nothing is sent anywhere except the page requests themselves.

## Limits

- Android runs periodic work at most every 15 minutes, and Doze can delay checks while the phone is idle. Settings has a button to exempt PageWatch from battery optimisation.
- Sites that only load more items on scroll (no "next" button) are counted for the first screen only.
- Respect each site's terms. PageWatch loads pages like a normal browser and does not get around logins, CAPTCHAs or bot protection.

## Build

GitHub Actions ([build.yml](.github/workflows/build.yml)) builds a signed release APK on every push to `main` and publishes it as release `v<versionName>`. The signing key comes from the repo secrets `PAGEWATCH_KEYSTORE_B64` / `PAGEWATCH_KEYSTORE_PASSWORD`, so every APK installs over the previous one.

For each release, bump `versionCode` and `versionName` in [app/build.gradle.kts](app/build.gradle.kts) and add a section to [CHANGELOG.md](CHANGELOG.md).

## Testing the scanner on a PC

```
node tools/scan.mjs https://example.com/ "Label to count" 10
```

This runs the same scanner and page walk in headless Chrome (Node 22+, no packages needed).

## Updates

Settings → Updates checks the latest GitHub release (public API, no login), downloads the APK into the app's cache, verifies that it is PageWatch, newer and signed with the same key, and installs it with Android's `PackageInstaller`. The download is deleted afterwards.
