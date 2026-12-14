# Changelog

## 0.6.1

- **No double prompts:** once the pop-up has shown a new version, you don't also get a notification for it (and none after "Later"). Opening PageWatch from the update notification goes straight to Settings → Updates without the pop-up.
- **Remembers a waiting update:** a new version found earlier is still shown (banner, pop-up, Settings) after PageWatch restarts, without asking GitHub again.
- **Never interrupts setup:** the pop-up only appears on the home screen. If you tap the update notification while setting up a monitor, your unsaved monitor is kept and Settings → Updates opens once you leave setup.
- Tapping outside the pop-up only closes it for now; only "Later" keeps it quiet until the next version. Every update decision is written to the log.

## 0.6.0

- **Update notification:** while PageWatch runs its checks, it looks for a new version at most twice a day and notifies you once per new version ("PageWatch X is available. Tap to update."). Tapping it opens Settings → Updates. The notification has its own "Updates" channel, so you can switch it off separately.
- **Update pop-up:** when you open PageWatch and a new version is waiting, a pop-up offers "Update now" or "Later". "Later" keeps it quiet until the next version; the banner and Settings still show it.

## 0.5.0

- **Update from inside the app:** Settings → Updates → "Check for updates" finds a new version on GitHub, downloads it and installs it over the current one. Android asks you to confirm (and, the very first time, to allow PageWatch to install updates). The downloaded file is deleted afterwards, so nothing piles up in Downloads.
- PageWatch checks for a new version at most twice a day when you open it, and shows a banner on the home screen when one is ready.
- Before installing, the app checks that the download is PageWatch, newer, and signed with the same key.

## 0.4.0

- **Notify when a number changes:** three new conditions, "changes", "goes up" and "goes down", compare each check with the previous one. The notification shows the old and new number, e.g. "Items in the list: 172 → 173". The first check only notes the number. If a check reaches fewer pages than last time, it checks again before notifying, so one page that didn't load doesn't cause a false alert.
- **Count the items in a list:** the scan now also finds repeated cards and rows (news posts, notices, products) as "Items in the list", with an example title, so you don't need a CSS selector. Statuses still come first on pages that have them.
- **Longer lists:** up to 60 pages per check (25 by default), with more time for long walks. On sites whose "Next" button is a normal link, the walk stops at the last page right away instead of waiting.
- The sentence understands "when it changes / goes up / goes down" ("wanneer het verandert / stijgt / daalt").

## 0.3.0

- **Log:** Settings → Log shows what happened during every check: when the alarm fired and how late, the phone's state (screen, Doze, battery saver, network, notifications), each page's count, what the page showed when nothing could be counted, and whether a notification was sent. "Save to Downloads" writes it to a text file you can send.
- **Notification at every check while the condition is true:** before, you only got one notification at the moment it became true. That is now an option per monitor, on by default. Turn it off in the monitor's settings to get the old behaviour.
- **Retries an empty page:** if a check finds nothing to count, PageWatch waits 15 s and loads the page once more, skipping the cache, before it reports a failure.
- **Blocked notifications are visible:** a banner on the home screen and the Settings status now also notice notifications switched off in Android's settings, and Settings has a "Send a test notification" button.

## 0.2.0

- **On time:** checks are now planned with exact alarms instead of Android's job scheduler, which could postpone "every 15 minutes" by hours. Each card shows when the next check is due.
- **Fewer "took too long to load":** a check runs as a short foreground service (a quiet "Checking…" notification while it runs), and the page renderer is kept at normal priority, so Android no longer freezes the page halfway through a background check.
- **Clearer failures:** a page that stops responding fails after 45 s instead of 4 minutes, and the history shows where a check got stuck, how long it took, and the count per page.
- **New look:** PageWatch colours (teal and blue, like the icon), gradient cards per state (met, not yet, failed, paused), a mini chart on every card and a chart of recent checks with the threshold line.
- A banner on the home screen when battery optimisation can still delay checks.

## 0.1.1

- The page step shows which site you are on. If the site sends you elsewhere (on some sites declining cookies or the age check does that), you get a warning and a "Back to ..." button, and scanning the wrong site is blocked.
- You don't have to close pop-ups before scanning: PageWatch reads the page behind them.
- "Nothing found" now stays on the page step with a clear message, instead of jumping to the CSS selector screen.
- Plain http pages can be opened.
- Settings → Updates: shows the installed version and opens the latest release. Install the new APK over the old one; your monitors are kept.

## 0.1.0

First version.

- Describe what you want in a sentence (English or Dutch), for example "check example.com every 15 minutes and tell me when 2 or more are available". The address, interval and condition are filled in for you.
- Open the page in the app, close pop-ups yourself, and scan: PageWatch finds statuses and labels it can count, also on the next pages.
- Pick one or more statuses, a condition (≥ > = ≤ <) and a number, and how often to check (15 min to 4 h).
- Counts across all pages by tapping "next", and stops at the first page with only the end status (such as Offline).
- Background checks with a notification when the condition is met, and optionally when it stops being met.
- History of the last 40 checks; Test button that runs a check exactly like the background check.
- English and Dutch, following the phone's language or chosen in Settings.
