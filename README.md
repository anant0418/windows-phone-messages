# Messages — Windows Phone style messages app

Version 1.0 (versionCode 1), package `com.manualcam.messages`.

- Written in Kotlin, using the Android framework only.
- Builds with minSdk 31 / targetSdk 35, AGP 8.7.3, Kotlin 2.0.21 and Gradle 8.11.1.
- Made for the Moto G86 Power on Android 16. Works on any phone with Android 12 or later.

It follows the MessagesFlow and MessagesIncoming prototypes on the design canvas.

## What it does

### List
- **Pivot header:** all, unread and archived. Tap a name, or swipe sideways.
- **Search:** finds names, numbers and the text of messages.
- **Rows:** each shows the person's photo or colour tile, their name and the last message. Unread conversations have the name in the accent colour and a count. Pinned ones stay at the top.
- **Hold a conversation** for: pin to top, mark as read or unread, archive (or move back to all), and delete. Delete asks first.
- **New message button:** type a name or number in "to", then pick a contact or "send to <number>".
- **Sharing:** text shared from another app opens "new message" with the text ready to send.

### Conversation
- Windows Phone bubbles with the corner tail. Yours are in the accent colour and theirs are grey, with day headings and times.
- Your last message shows **sending… / sent / delivered**. A failed one shows **not sent · tap to try again**.
- The call button opens Phone with the number.
- **Reply box:**
  - It grows up to 5 lines.
  - Past 100 characters it shows "x left · n messages".
  - On a dual-SIM phone, a **SIM1 / SIM2** button switches the SIM. The choice is remembered for each conversation.
- **Hold a bubble** for copy, forward and delete, plus "send again" for a failed one.
- Pictures in picture messages (MMS) already saved on the phone are shown, and tap to open.
- **No reply box:** business senders (such as AX-HDFCBK) and group conversations show a note instead.

### A message comes in
- **Using another app:** if **message banner over apps** is allowed in settings, the Windows Phone banner drops in for 5 seconds.
  - It has **reply**, which you type right in the banner, and **mark as read**.
  - A second message from the same person joins it, for example "maya rao (2)".
  - Tap it to open the conversation, or swipe it up to put it away. It stays in the notifications.
- **Locked or asleep:** the notification shows on the lock screen with reply and mark as read.
  - Settings › lock screen can hide the text, so it shows "new message" only.
  - The lock screen itself is Android's own, so this part doesn't look like the prototype's Windows Phone lock screen.
- **Conversation already open:** a short buzz, and the message is marked read.
- **Text reply from a call:** works with the Phone app's "text reply", or any phone app's.

### Settings (··· by "MESSAGING")
- default messages app
- message banner over apps
- lock screen text
- delivery reports
- accent colour
- notifications

## First start
1. Allow SMS, contacts, phone and notifications.
2. Choose **Messages** as the default messages app when Android asks. Android lets only the default messages app send, receive and delete SMS. Until you choose it, a "make this your messages app" bar shows.
3. Optional: turn on settings › message banner over apps.

## Not in this version
- **Sending or downloading picture messages (MMS)**, including group messages. When an MMS arrives, you get a "picture message" notification, but it isn't downloaded. The attach (+) button from the prototype is left out for now.
- **RCS / chat features.** Android doesn't let other apps use them.

## Build
Push to GitHub. The **Build APK** workflow makes a debug APK. Download it from the run's Artifacts section.

## Files

| File | What it holds |
|---|---|
| `MainActivity.kt` | list, pivot, search, menus, new message, settings |
| `ConversationActivity.kt` | bubbles, statuses, reply box, SIM switch, message menu |
| `Sms.kt` | the pieces that send and receive SMS, and the incoming banner: `Sender`, `SmsReceiver`, `StatusReceiver`, `MmsReceiver`, `RespondService`, `Alerts` (notifications with reply) and `Banner` |
| `Data.kt` | conversations, messages, contacts and photos |
| `Metro.kt`, `Motion.kt`, `Ui.kt`, `Widgets.kt`, `Views.kt`, `CrashReport.kt` | shared with the other apps |
