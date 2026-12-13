# CouchWeb Remote

<!-- impeccable:product-schema 1 -->

## Platform

web

## Users

The remote is for someone controlling CouchWeb on an Android TV from their phone. The design assumes one-handed use while watching the TV.

## Operating context

The TV shows a QR code and serves the remote from its own local HTTP address. The Android package contains the HTML, CSS, JavaScript and icons. The remote must start without an internet connection. Its controls need a live connection to the TV.

## Capabilities and constraints

- Navigate the TV browser, point, scroll and type from the phone.
- Control web video and the native player, including seeking when the duration is known.
- Manage the TV’s saved sites, revisit history and open installed TV apps.
- Control cursor speed, browser modes and blocking preferences.
- Treat the TV as the source of truth. The wire protocol lives in MainActivity and RemoteServer.
