# Home Assistant notifications

Let the TV tell you when the washing is finished. If you’re in the middle of
a show, press **Remind me later** and have Home Assistant ask again.

**Opah 0.7.4** · [Connect your TV](#connect-your-tv) · [Send a message](#send-a-message) ·
[Add a button or picture](#pictures-and-buttons) · [Troubleshoot](#if-messages-do-not-appear)

## Connect your TV

You’ll need [Opah on the TV](installation.md) and a Home Assistant server
the TV can reach. Opah uses Home Assistant’s built-in
[Mobile App integration](https://www.home-assistant.io/integrations/mobile_app/),
which is enabled by default. You can skip Frigate and the phone app.

1. On **Choose services**, select **Home Assistant** or **Both** and choose
   **Continue**. Already using Opah? Open **Settings → Connections → Home Assistant**.
2. Enter the Home Assistant **Server address** (preferably `https://`) and a
   distinctive **TV name**, such as `Opah living room TV`.
3. Choose **Sign in** and complete verification on the TV. If Opah warns about
   unencrypted HTTP, only continue on a private network you trust.

| Where you started | How to turn on messages |
| --- | --- |
| Guided setup | Turn on **Home Assistant messages**. Choose **TV pop-ups** for banners over other apps. Review privacy, allow the requested Android permissions and choose **Apply choices**. |
| Settings | Open **Message settings** and turn on **Receive notifications**. If asked, allow notifications and let Opah appear over other apps. Return to Opah and check the switch is on. |

If Settings is locked, **Set up Home Assistant** lets you sign in for the
first time without an Opah PIN. You’ll need to unlock Settings to manage
the saved connection.

## Send a message

Try a message from Home Assistant before building an automation.

1. **In Home Assistant**, open [**Settings → Tools → Actions**](https://www.home-assistant.io/docs/tools/dev-tools/).
   On older versions, look for **Developer Tools → Actions**.
2. Choose the Mobile App notification action for your TV. Replace
   `notify.mobile_app_opah_living_room_tv` in every example with **the exact
   action name shown for your TV**.
3. Enter **Laundry** as the title and **The washing is finished** as the
   message, or switch to **YAML mode** and paste the action below.
   Select **Perform action**.

```yaml
action: notify.mobile_app_opah_living_room_tv
data:
  title: Laundry
  message: The washing is finished
```

**Seeing “New notification”?** Opah hides message text by default. Open
**Settings → Notifications → Home Assistant messages**, turn on **Show message
details** and send another message. Anyone watching the TV can read it.

<details>
<summary><strong>Did the message reach Opah?</strong> Test delivery separately from the banner</summary>

In Opah, choose **Settings → Connections → Check setup → Listen for a Home
Assistant test**. Within five minutes, use the same TV action in Home Assistant.
Replace the **message** with the exact text shown on the TV, including the
digits, and send it.

**Test message received** confirms delivery. If there’s no banner, check
[the pop-up settings](#if-messages-do-not-appear). **Show a fictional TV
pop-up** in guided setup tests only how a banner looks.

</details>

## Pictures and buttons

In **Settings → Notifications → Home Assistant messages**, turn on **Show
message details** first. Pictures and buttons each have their own switch.
Both start off.

<p align="center">
  <img src="screenshots/35-home-assistant-message.png" width="640" alt="A Laundry message reads The washing is finished and offers Got it and Remind me later">
</p>

<details>
<summary><strong>Make “Remind me later” work</strong> with a one-minute test</summary>

This example adds just **Remind me later**. A Home Assistant automation
listens for your reply, waits one minute and sends a reminder.

**1. Set up the response in Home Assistant.** Go to **Settings → Automations
& scenes → Create automation → Create new automation**. Open the top-right
menu and choose [**Edit in YAML**](https://www.home-assistant.io/docs/automation/editor/).
Replace the contents of the new automation with this example, change the TV
action name and save it. Make sure the automation is on.

```yaml
alias: Remind me about the laundry on the living room TV
triggers:
  - trigger: event
    event_type: mobile_app_notification_action
    event_data:
      action: OPAH_LAUNDRY_LATER
      tag: living_room_laundry
actions:
  - delay: "00:01:00"
  - action: notify.mobile_app_opah_living_room_tv
    data:
      title: Laundry reminder
      message: The washing is ready to take out
      data:
        tag: living_room_laundry
mode: restart
```

**2. Send a button to the TV.** In Opah’s **Home Assistant messages**, turn on
**Allow automation buttons** and confirm **Allow buttons**. In Home Assistant,
send this action from **Tools → Actions → YAML mode**. Keep the button’s
`action` and the message’s `tag` identical to the values under `event_data`.

```yaml
action: notify.mobile_app_opah_living_room_tv
data:
  title: Laundry
  message: The washing is finished
  data:
    tag: living_room_laundry
    actions:
      - action: OPAH_LAUNDRY_LATER
        title: Remind me later
```

**3. Try the remote.** Press **Down** to select **Remind me later** and **OK**
to choose it. Enter your Opah PIN if asked and choose **Send request**.

**Request sent** means Home Assistant accepted the request. Look for
**Laundry reminder** a minute later. For everyday use, change the delay
to `"00:10:00"` and add the action from step 2 to your laundry automation.

</details>

<details>
<summary><strong>Add a picture</strong></summary>

Turn on **Show pictures**. If Home Assistant has a file at `/media/laundry.png`,
use its [notification path](https://companion.home-assistant.io/docs/notifications/notification-attachments/)
in the inner `data` section.

```yaml
action: notify.mobile_app_opah_living_room_tv
data:
  message: The washing is finished
  data:
    image: /media/local/laundry.png
```

**Still seeing text?** Opah starts with **Text only** previews. With only
Home Assistant connected, **Show pictures** alone can’t change that setting.
If you also use Frigate, check **Settings → Notifications → Frigate alerts
→ Customize Frigate alerts → Preview**. Choosing **Photo and details** or
**Blurred photo** changes what both services can show.

Private cameras, protected media and restricted or unconfirmed camera access
can hide pictures. A camera name in the message doesn’t grant access.
[Check what’s protected](security-model.md).

- Use a PNG or JPEG up to 2 MiB, at most 4,096 pixels on either side and
  12 million pixels in total. Opah doesn’t keep a picture archive.
- Use `/media/local/`, `/api/camera_proxy/camera.name` or
  `/api/image_proxy/image.name` on the connected Home Assistant server.
  A full address must use the same protocol, host and port. Redirects,
  links to other sites and URLs with query parameters won’t work.

</details>

**Buttons temporarily take control of the remote.** Press
**Down** to select one, **Left** or **Right** to move, **OK** to choose and
**Send request** to confirm. **Back** closes the pop-up.

> **On a shared TV**, only enable buttons you trust. Home Assistant decides
> what they do. Set up a PIN under **Settings → Privacy**. In **Protected
> areas**, turn on **Require PIN for Home Assistant buttons** to protect
> every press. Even with that off, a button can require a PIN with
> `authenticationRequired: true` alongside its `title`. Without a PIN set,
> Opah hides buttons that require one.

## What to expect

- **Banner time.** In **Settings → Notifications → TV pop-ups**, **Display
  time** starts at 10 seconds. It applies to both services. **Off** keeps
  Android notifications without an Opah banner. Frigate alerts get priority.
- **Message lifetime.** Messages and their buttons expire within five minutes.
  Set `timeout` in seconds alongside `tag` in the inner `data` section for a
  shorter lifetime. Reuse a tag to replace a message. Send `clear_notification`
  as the message with the same tag to clear it.
- **Button limits.** Opah supports up to three response buttons. Clearing or
  replacing a message, disconnecting or changing privacy can invalidate them.
  Opah tries a request once. Check Home Assistant before trying again if
  you’re unsure what happened. Links, typed replies, Android commands,
  video and spoken messages aren’t supported.
- **Quiet time.** **Settings → Notifications → Pause all notifications**
  pauses both services for 15 minutes or 1 hour. **Resume notifications**
  ends the pause early. Automations keep running. Missed messages aren’t
  replayed. Frigate snoozes and schedules apply only to Frigate.
- **Stop just these messages.** Turn off **Receive notifications** to keep
  your sign-in. To remove it, choose **Settings → Connections → Home Assistant
  → Disconnect**. Frigate stays connected. See [how to remove access](security-model.md)
  if the server was offline.

## If messages do not appear

| What you see | What to check |
| --- | --- |
| Sign-in won’t open | Check that Android System WebView is enabled on the TV. Sign-ins that redirect to a different website aren’t supported. |
| No action for the TV | Check that **Mobile App** is enabled and Opah finished signing in. After registering again, check the TV action name in your automations. |
| No **Listen for a Home Assistant test** | Resume paused notifications. Check **Receive notifications**, Android’s notification permissions for Opah and its Home Assistant channel, then wait for **Connected**. |
| Local push is disconnected | Leave the TV on. Once Opah reconnects, send a fresh message. Offline messages aren’t queued. If asked to sign in again, disconnect Home Assistant and reconnect it. |
| **Test message received**, but no banner | Under **Settings → Notifications → TV pop-ups**, check **Display time** and allow Opah to appear over other apps. |
| A button is missing | Check **Show message details** and **Allow automation buttons**. If the button requires a PIN, set one up first. Send a fresh message. |
| **Request sent**, but no reminder | Check the saved automation in Home Assistant. Look for a matching action and tag, the delay and the correct TV’s notification action. |

[Opah](../README.md) · [See the setup screens](screenshots.md) · [TV compatibility](compatibility.md)
