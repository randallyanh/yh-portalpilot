# Security

PortalPilot handles untrusted web pages on untrusted networks, so security reports are very welcome.

Please report a vulnerability privately via GitHub's *Report a vulnerability* (Security tab) rather
than a public issue. Include the Android version, the PortalPilot version and, if possible, a page
that reproduces the problem.

## Threat model in short

- A Wi-Fi network (and its login page) may be hostile. PortalPilot never runs page scripts, never
  sends personal data, and only follows `http`/`https` links.
- All traffic for a sign-in is bound to that Wi-Fi network, never mobile data.
- Certificate checks are normal, except that a login page on a *local* address (the gateway)
  may use a self-signed certificate. Nothing secret is sent there.
- Text taken from pages (titles, button labels) is shortened and cleaned before it is shown in a
  notification.
