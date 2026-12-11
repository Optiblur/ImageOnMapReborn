# Security Policy

## Supported versions

Security fixes are released for the newest version only. If you are on an older version, update first – the
problem may already be fixed (see the [Changelog](CHANGELOG.md)).

| Version | Supported |
|---|---|
| 1.2.x (newest) | ✅ |
| older | ❌ |

## Reporting a vulnerability

**Please don't open a public issue for a security problem.** Everyone could read it before a fix is out.

Report it privately instead: open the [Security](https://github.com/Optiblur/ImageOnMapReborn/security) tab
and click **Report a vulnerability**. Only you and the maintainer can see the report.

Please include:

- the plugin version (`/maptool info` shows it) and the server software and version,
- what an attacker can do and what they need for it (e.g. a normal player with `/tomap`),
- the steps to reproduce it, and the link, file or command used, if there is one.

## What happens next

ImageOnMapReborn is maintained by one person in their free time, so please be patient:

- you get a reply within 7 days,
- once the problem is confirmed, a fixed version is released as soon as possible and marked as a security
  update in the [Changelog](CHANGELOG.md),
- if you want, you are credited in the changelog.

Please wait with publishing details until the fixed version is out.

## What counts as a vulnerability

Examples of what to report:

- getting around `download.block-private-addresses`, the website whitelist or the download limits,
- reading files outside the upload folder with `/tomap file:`,
- crashing or freezing the server with a picture or GIF despite the limits in `config.yml`,
- doing something a permission should prevent, e.g. changing or deleting another player's maps,
- placing or changing posters where a protection plugin should stop it.

Not a vulnerability:

- problems that only appear after a protection is turned off in `config.yml` or given away with a
  permission (e.g. `imageonmap.bypasswhitelist`, which everyone has by default),
- admins misusing admin commands they were given on purpose (e.g. `/givemap` or `/maptool reload`),
- bugs in the server software, in other plugins or in the original ImageOnMap.

Ordinary bugs go to [Issues](https://github.com/Optiblur/ImageOnMapReborn/issues), as described in
[CONTRIBUTING.md](CONTRIBUTING.md).
