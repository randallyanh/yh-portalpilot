# Contributing

Thanks for helping. The most useful contribution is a **real login page** that PortalPilot gets wrong.

## Adding a login page to the test corpus

1. Save the page's HTML into `app/src/test/resources/portals/<system>-<what>.html`.
   Remove personal details: MAC/IP addresses can stay as made-up values, but names, emails,
   booking or room numbers must go. Keep the structure (forms, inputs, buttons, scripts).
2. Add one line to `app/src/test/resources/portals/cases.txt` saying what should happen:
   - `block:PASSWORD` / `block:PERSONAL_INFO` / `block:ACCESS_CODE` / `block:PAYMENT` / `block:NO_ACTION`, or
   - `POST https://host/path` (or `GET ...`) followed by `+text` the request must contain and `-text` it must not.
3. Run `./gradlew testDebugUnitTest`, then fix `core/Planner.java` or `core/Html.java` until it passes.

## Rules the code must keep

- **No dependencies.** The app uses only the Android framework. CI fails if the APK contains
  Kotlin, AndroidX or other library code.
- **No new permissions** without a discussion in an issue first.
- **Never submit personal data.** Pages asking for passwords, personal details, codes or payment
  are left to the person. Marketing opt-ins are never ticked.
- **Nothing leaves the phone** except requests to the login page and the connectivity checks.
- Decision logic stays in `core/` as plain Java, so it can be unit tested without a phone.

## Building

JDK 17+ and the Android SDK (platform 36):

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug
```

Write commit messages in the imperative ("Handle Cisco pass-through pages").
