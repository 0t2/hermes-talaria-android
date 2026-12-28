# Talaria privacy policy

_Draft. To be published at 0t2.me. Effective date: to be set on publication._

Talaria is an Android app for talking to a Hermes Agent dashboard that you run yourself. It is made by 0t2 and is open source under the MIT licence.

## The short version

Talaria has no servers of its own. The developer receives nothing from the app: no account, no analytics, no crash reports, no advertising. What you type, say and send goes only to the Hermes dashboard you connect it to, with one exception: in live voice, your audio goes straight to the speech provider set up on that dashboard.

## What the app handles, and where it goes

| Data | Why | Where it goes |
| --- | --- | --- |
| Dashboard address, username and session | To sign you in and keep you signed in | Stored on your device, encrypted with a key held in the Android Keystore. Sent only to that dashboard. |
| Your password | To sign in | Sent to your dashboard once, when you sign in. Not stored by the app. |
| Messages, pictures and files you send | To chat with your agent | Sent to your dashboard. Recent chats are kept on your device so they can be read offline. |
| Your voice, on the Voice screen or when you dictate a message | To talk with a bot hands-free, or to speak a message instead of typing it | Recorded only while a voice conversation or a dictation is running. On the Voice screen, on-device models tell when you have finished speaking. The audio is sent to your dashboard, whose speech provider turns it into text. |
| Your voice, in live voice | To talk with the agent in real time | Recorded only while live voice is connected. Your dashboard sets up the connection; the audio then goes straight between your device and the speech provider set up on that dashboard. |
| Extra headers, such as a proxy's access token | To reach a dashboard behind a proxy | Stored on your device, encrypted. Sent only to that dashboard's host, over HTTPS. |
| Notification and display settings | To remember your preferences | Stored on your device. |
| Real-time notifications, if you turn them on | To tell you about a reply or a scheduled report as it happens | Your Hermes host sends each notification, encrypted for your device, through the Talaria Notify plugin you installed there to the server of the distributor app you chose (ntfy, for example). That server and that app see when a notification arrives and how large it is, not what it says. The address notifications are sent to and the keys that open them are stored on your device, encrypted. The address and the public key a notification is encrypted with are given to your dashboard and kept by the plugin on your Hermes host until you turn the feature off. Off unless you turn it on; no Google service is involved. |
| Notification record | To let you find out why a notification did or did not come | Stored on your device for up to 7 days: times, steps and Hermes profile names, no message text. It leaves the device only if you copy it. |

Your Hermes host, and any AI or speech provider you set up there, handle your data under their own terms. Talaria does not choose or control them.

## Other parts of Android and Google

- **QR codes**: scanning uses Google's code scanner, part of Google Play services, which reads the code on your device.
- **Photos and videos** are captured and previewed on your device. Confirming a capture adds it to the draft. Sending the message transfers its attachments to your Hermes dashboard.
- **Pages the agent makes** cannot reach the network. If such a page names scripts or styles on public websites, Talaria asks first, and loads them for that page only after you allow it.
- **Notifications** are shown by Android. When the app lock is on, they hide what the message says.
- **Real-time notifications** are delivered by a UnifiedPush distributor app that you install and choose yourself. It handles them under its own terms.

## Permissions

- **Internet and local network**: to reach your dashboard, at home, on a tailnet or online.
- **Camera** access is requested when you open Camera in the attachment menu. You can still pick existing photos without it.
- **Microphone** access is used for voice features, dictation and recording a video with sound. If you decline, you can still record silent video.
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
