# Talaria privacy policy

_Draft. To be published at 0t2.me. Effective date: to be set on publication._

Talaria is an Android app for talking to a Hermes Agent dashboard that you run yourself. It is made by 0t2 and is open source under the MIT licence.

## The short version

Talaria has no servers of its own. The developer receives nothing from the app: no account, no analytics, no crash reports, no advertising. What you type, say and send goes only to the Hermes dashboard you connect it to.

## What the app handles, and where it goes

| Data | Why | Where it goes |
| --- | --- | --- |
| Dashboard address, username and session | To sign you in and keep you signed in | Stored on your device, encrypted with a key held in the Android Keystore. Sent only to that dashboard. |
| Your password | To sign in | Sent to your dashboard once, when you sign in. Not stored by the app. |
| Messages, pictures and files you send | To chat with your agent | Sent to your dashboard. Recent chats are kept on your device so they can be read offline. |
| Your voice, on the Voice screen | To talk with a bot hands-free | Recorded only while a voice conversation is running. On-device models tell when you have finished speaking; the audio is sent to your dashboard, whose speech provider turns it into text. |
| Extra headers, such as a proxy's access token | To reach a dashboard behind a proxy | Stored on your device, encrypted. Sent only to that dashboard's host, over HTTPS. |
| Notification and display settings | To remember your preferences | Stored on your device. |

Your Hermes host, and any AI or speech provider you set up there, handle your data under their own terms. Talaria does not choose or control them.

## Other parts of Android and Google

- **QR codes**: scanning uses Google's code scanner, part of Google Play services, which reads the code on your device. Talaria itself asks for no camera permission.
- **Taking a photo** opens your device's camera app.
- **Pages the agent makes** cannot reach the network. If such a page names scripts or styles on public websites, Talaria asks first, and loads them for that page only after you allow it.
- **Notifications** are shown by Android. When the app lock is on, they hide what the message says.

## Permissions

- **Internet and local network**: to reach your dashboard, at home, on a tailnet or online.
- **Microphone**: only for the Voice screen, and only while a voice conversation is running.
- **Notifications** and **running in the foreground**: to follow a reply that is still being written and tell you when it is done.
- **Starting at boot**: to resume checking for replies after your device restarts.

## Keeping and deleting data

Everything Talaria keeps is on your device. Signing out of a dashboard removes its session; removing it removes everything kept for it. Uninstalling the app, or clearing its storage, removes all of it. Data on your Hermes host stays there until you delete it on that host.

## Children

Talaria is not meant for children under 13.

## Changes

Changes to this policy are published at this address, with a new effective date, and noted in the app's [changelog](https://github.com/0t2/hermes-talaria-android/blob/main/CHANGELOG.md).

## Contact

Questions about privacy: open an issue at [github.com/0t2/hermes-talaria-android](https://github.com/0t2/hermes-talaria-android/issues), or write to the address listed on the Google Play page.
