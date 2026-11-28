# PortalPilot

**Signs you in to public Wi-Fi login pages automatically, and again every time the sign-in expires. On Android.**

Libraries, cafés, airports, hotels and trains often put free Wi-Fi behind a page where
you tick "I accept the terms" and press *Connect*. Many of these sign-ins also expire,
for example every two hours, and you have to do it all again. PortalPilot does it for you
in a few seconds. You don't need to open anything.

[中文说明](#中文说明)

## What it does

1. Android notices that the Wi-Fi network wants a sign-in, and wakes PortalPilot.
2. PortalPilot loads the login page **over that Wi-Fi network only**. It then decides
   whether the page is a plain "accept the terms" page.
3. If it is, PortalPilot ticks the terms box and presses the accept button. Then it checks
   that the internet really works (see *What it talks to* below).
4. Then it exits. It shows a quiet notification: *Signed in to Free Library Wi-Fi*.

The first time it sees a new login page, PortalPilot **asks you** with a notification
(*Accept & remember* / *Never*). After that, that page is handled automatically.
You can switch this to "accept new pages without asking".

## What it will never do

PortalPilot refuses to submit a login page that asks for any of these:

| The page asks for | What PortalPilot does |
|---|---|
| a password | lets you sign in yourself |
| personal details (email, phone, name, address, membership number) | lets you sign in yourself |
| a voucher, access code or room number | lets you sign in yourself |
| payment or card details | lets you sign in yourself |

It ticks only boxes that plainly say you accept the terms or conditions. It never ticks
marketing boxes (newsletters, offers, partners), and unticks them if the page pre-ticked them.
If the page *requires* any other box or choice, PortalPilot leaves the page to you.

## Performance

- **No background service.** PortalPilot registers one network request with Android, for
  "Wi-Fi network that needs a sign-in". Android itself wakes the app when that happens.
  Between sign-ins, nothing of PortalPilot is running.
- A sign-in typically takes 1 to 3 seconds of work, and never more than 40 seconds. Then the
  process ends.
- **Two deliberate exceptions to "no polling":**
  - When PortalPilot cannot finish a network (it needs you, or it failed), it looks again
    after 2, 10 and then every 30 minutes while you stay on that network. These checks
    send nothing over the network until it is time to try again.
  - Once it has learned how long a page's sessions last (say two hours), it checks
    about once a minute around the expected end and signs in again straight away.
    Android itself can take up to ten minutes to notice.
- The release APK is about 90 KB. **It contains no third-party code**: no libraries, no
  Kotlin runtime, no AndroidX, no analytics or ad SDKs. CI checks this on every build.

## Security and privacy

| Permission | Why |
|---|---|
| `INTERNET` | load and submit the login page |
| `ACCESS_NETWORK_STATE` | learn which Wi-Fi network needs a sign-in |
| `POST_NOTIFICATIONS` | ask about new pages; report results |
| `RECEIVE_BOOT_COMPLETED` | resume watching after a restart |

That is the complete list. There is no location permission: PortalPilot identifies login
pages by their address and title, not by Wi-Fi name. There are no contacts, no storage
access and no accessibility service.

- **What it talks to.** The login page, and the same connectivity-check addresses Android
  and Apple devices use: `connectivitycheck.gstatic.com`, `www.google.com/generate_204`,
  `cp.cloudflare.com` and `captive.apple.com`. These receive an ordinary empty request
  with a browser-like user agent (some login pages only work for browsers). Nothing else.
  There are no accounts and no telemetry.
- **What it keeps.** The login pages you allowed or blocked, and a short history (the last
  300 events), in the app's private storage. Nothing is backed up. *Forget everything*
  deletes it. Debug builds also keep the last login page seen, for bug reports.
- **Traffic is pinned to the captive network.** It never goes over mobile data.
- **Certificates are checked normally.** The check for "internet works" is always strict.
  There is one narrow exception: a login page on a *local* address, such as the Wi-Fi
  gateway itself, may use a self-signed certificate. That is tolerated because the network
  already controls the unencrypted login flow, and nothing secret is ever sent there.
- A login page can never send PortalPilot to the phone itself (`localhost`).
- **A fake network with the same name gains nothing.** All PortalPilot ever does on a
  login page is press an accept control that the page itself provides. It never sends your
  data.
- The parsing code reads HTML as plain text, in a single pass, so a hostile page cannot
  slow it down. It never runs a page's scripts. When a button sets a hidden field with a
  tiny script (for example `answer.value='1'`, or `sb('1')` calling such a function),
  PortalPilot reads that assignment and applies it. It doesn't execute it. If the value
  can't be read that way, it doesn't press the button.
- Text taken from a page (its title, a button label) is shortened and cleaned before it is
  shown in a notification.

See [SECURITY.md](SECURITY.md) for the threat model.

## Compatibility

Android 10 (API 29) or newer. Development and testing happen on HyperOS 3 (Android 16);
the page rules are tested against the login pages in `app/src/test/resources/portals`.
On a real FortiGate guest network, PortalPilot signed in again about a second after Android
noticed that the session had ended, with nobody touching the phone. Reports from other
phones and networks are very welcome.

Some phone makers stop background apps aggressively, for example Xiaomi, Huawei, OPPO,
vivo and Samsung. The app shows a short *Finish setup* checklist. Allow notifications and
set the battery option to *No restrictions*. On HyperOS, signing in works with *Auto-start*
off, but allowing it lets PortalPilot resume by itself after a restart or an update;
otherwise it resumes the next time you open it.

## Limitations

- Pages that need JavaScript to show their form (single-page apps) aren't handled yet.
  A learn-once mode using a WebView is planned.
- Android checks the network on its own schedule. On networks where Android's own check is
  blocked, it can take a few minutes to notice that a session expired.

## Building

You need JDK 17 or newer and the Android SDK (platform 36).

```sh
./gradlew testDebugUnitTest    # page parser, decision rules, login-page corpus, hostile input
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb logcat -s PortalPilot      # see what it does
```

## How the code is organised

| File | Role |
|---|---|
| `core/Html.java` | Small, forgiving HTML reader for forms, links, labels and redirects. Pure Java. |
| `core/Planner.java` | The decision rules: accept or ask the person, and what to tick and press. Pure Java and unit tested. |
| `Engine.java` | One sign-in: check internet, find the page, follow redirects, submit, verify. |
| `Http.java` | HTTP client bound to the captive network, with a per-sign-in cookie jar. |
| `Watcher.java` | Asks Android to wake the app for "Wi-Fi needs sign-in". |
| `PortalReceiver.java` | Handles the wake-up. |
| `Notifier.java`, `ActionReceiver.java` | Notifications and their buttons. |
| `Store.java` | Trusted and blocked pages, history and back-off state, kept on the phone. |
| `SessionJob.java`, `RearmJob.java` | Sign in again when a session ends; resume watching later. |
| `MainActivity.java` | The one screen. |

Contributions are welcome, especially **real login pages that PortalPilot gets wrong**.
See [CONTRIBUTING.md](CONTRIBUTING.md): save the page with personal details removed and add
one line saying what should happen.

## License

Apache License 2.0. See [LICENSE](LICENSE).

---

## 中文说明

PortalPilot 自动登录图书馆、咖啡店、机场、酒店这类"勾选同意条款、点一下连接"的公共
Wi-Fi。很多这种网络每隔一段时间（比如 2 小时）就要重新登录，PortalPilot 会在几秒内替你完成。

- **省电**：没有常驻后台。网络需要登录时，由 Android 系统唤醒它，处理完就退出（最多 40 秒）。
- **省心**：每个新的登录页只问你一次，之后全自动。
- **安全**：
  - 只用 4 个基本权限，不要定位。
  - 没有任何第三方代码、广告、统计，也不需要账号。
  - 遇到要密码、个人信息、验证码、房间号、付款的页面，绝不自动提交，交给你自己处理。
  - 只勾选明确写着"同意条款"的选项；营销、订阅类选项一律不勾，页面预先勾上的也会取消。
