# Compatibility and troubleshooting

**Opah 0.8.0** · [Tested versions](#tested-versions) · [Report a problem](#report-a-compatibility-problem) · [Back to Opah](../README.md)

**A preview works, but live video won’t start?** Run [Check camera compatibility](#camera-video-formats)
on one camera first. A preview is a still picture. Standard live video uses
a separate connection and needs a video format your TV can play.

| What you see | Where to start |
| --- | --- |
| The server won’t connect, a camera is missing or a preview looks old | [Check the connection and the camera list](#camera-previews-and-connection-problems) |
| The camera left out video setup information | [Try another connection](#another-live-connection) |
| The stream is too large or video stalls | [Check video size and format](#camera-video-formats) |
| No sound, a stretched picture or missing controls | [Check the player](#audio-and-live-controls) |
| One camera works, several don’t | [Camera groups and picture-in-picture](#camera-groups-and-controls) |
| A recording is missing | [Activity and History](#activity-playback) · [Saved clips](#clips-and-incidents) |
| Search is unavailable or misses an event | [Check Search](#activity-search) |
| Alerts don’t arrive or the TV goes to sleep | [TV alerts and Monitor](#tv-alerts-and-monitor-mode) |
| Too many camera alerts interrupt your show | [Choose which camera alerts reach the TV](#choose-which-camera-alerts-reach-the-tv) |

## Camera previews and connection problems

**Nothing loads.** Open **Settings → Connections → Check setup** for a saved
connection. Check whether you can open Frigate on another device on the TV’s
network. If you can, open **Settings → Connections → Frigate** on the TV.
Choose **Try again** after an interruption or **Change connection** to fix
the details. [Connect to Frigate](installation.md#connect-to-frigate)

**One camera is missing.** Check whether the same account can see it in
Frigate. On a shared TV, check [camera locks](security-model.md#in-everyday-terms).
If you chose **Hide from Cameras**, **Restore** on **Cameras** brings hidden
cameras back. **Restore also clears your camera and view favorites.**

**The picture hasn’t changed.** On **Cameras**, hold **OK** on the preview
and choose **Refresh preview**. Press **OK** briefly to open live video.
If every preview updates but every live camera fails, [check the live video route](#network-setup).

## Camera video formats

1. Open **Settings → Cameras & playback → Troubleshoot playback**.
   Choose **Check camera compatibility** at the [top of the list](screenshots/38-playback-settings.png).
2. Choose the camera, then **Automatic**. Video may restart during the check.
   Look under **Last check** to see whether Opah saved a choice for that camera.
3. Open the camera from **Cameras**. If it plays, you’re done.

If it still won’t play, use the message on the TV to pick the next step.

| What happens | What to try |
| --- | --- |
| The camera didn’t provide setup information | Choose **Try another connection** if offered, or [start it from Cameras](#another-live-connection). Changing the sound setting can’t supply missing video information. |
| **This stream is too large for the TV to play** | Select **Video stream** if offered. Pick a lower resolution. If there’s only one stream, ask whoever manages Frigate whether they can add a smaller one. |
| Video stays on **Preparing** | Run the check with **Reliable connection**, then **Reliable video only** if needed. If only the second works, the camera’s audio may be part of the problem. |
| Video starts but freezes or stutters | Try **Settings → Cameras & playback → Default live quality → Low bandwidth**. This changes the default for other cameras too. Restore your previous setting after the comparison. |

**Want to undo a saved choice?** In **Check camera compatibility**, highlight
the camera, press **Right** and select **Reset**. Opah will choose again the
next time you open it.

<details>
<summary><strong>How to check the stream, resolution and video format</strong></summary>

Open **Settings → Cameras & playback → Troubleshoot playback → Playback diagnostics**.
Look for **Video**, **Resolution** and **Audio** under the stream you tried.
In this fictional example, the useful details for a bug report are **H.264,
2560 × 1440, AAC**. Keep camera and stream names private.

![Playback diagnostics for a sample Front Entry camera with two streams. Main shows H.264 video at 2560 × 1440 with AAC audio.](screenshots/16-diagnostics.png)

- **H.264** is a good first choice. **H.265** needs support from the TV at
  the camera’s actual picture size. Even a 4K TV can have limits on the width
  or height it can play from a camera.
- If every available decoder reports that a picture is too large, Opah stops
  that attempt. Some TVs don’t report their limits. In that case, trying a
  smaller stream is the quickest check.
- If you manage the camera, try plain H.264 with **Smart Codec**, **H.264+**
  or **H.265+** turned off. Check that the camera sends full frames regularly.
  The setting may be called **I-frame interval** or **keyframe interval**.
  [Frigate’s camera setup guide](https://docs.frigate.video/frigate/camera_setup/)

Opah can choose among existing streams. Changing the connection or stretching
the picture won’t create a smaller stream or convert H.265 to H.264.

</details>

<a id="optional-https-live-video"></a>

## Another live connection

If the usual connection can’t start a stream, try watching one camera through
the same address you use to sign in to Frigate.

1. On **Cameras**, hold **OK** on the camera.
2. Choose **Play using another connection**. If it works, you can keep
   watching for this session.
3. Press **Back** to leave. An open dialog closes first. Next time, a short
   press of **OK** starts with the standard connection.

**The option is missing.** You need Frigate **0.18.2 or a compatible later
stable 0.18 release**, an available stream for that camera and permission to
watch it. Earlier releases and prereleases don’t offer this path. Use a signed-in
`https://` address with a certificate the TV trusts. See [network setup](#network-setup)
for existing private connections.

**The option appears but fails.** Select **Try again**, **Video stream**
or **Choose another connection → Standard connection** when offered. If you
use a reverse proxy, check that it passes Frigate’s live video WebSocket.
The web page can load even when that route is blocked. A redirect or a
certificate error stops playback.

### Optional automatic recovery

If this solved a **missing setup information** error, open
**Settings → Cameras & playback → Troubleshoot playback** and turn on
**Try another connection automatically**. It starts off and resets when you
change the saved connection.

For this particular error, Opah tries the same stream through the other
connection before trying a smaller stream. It respects an explicit stream
choice. If a smaller stream works, it can stay in use. Turning the setting
off stops an automatic attempt. Access, privacy and certificate checks still apply.

<details>
<summary><strong>What changes during a manually chosen session?</strong></summary>

- You stay on the stream and connection you choose. **Automatic** quality
  first looks for a stream with the camera’s name, then uses the configured
  order. A **Main** label alone gets no preference. **Best quality** and
  **Low bandwidth** still apply when you choose them.
- Picture-in-picture is unavailable. **Home** stops playback. Returning to
  Opah starts a fresh connection to the stream after checking access again.
- The manual choice leaves your startup camera unchanged. Neither this
  session nor automatic recovery changes groups, Monitor, recordings or
  notification previews.

</details>

## Audio and live controls

Press **OK** once to show hidden controls. Move along the row to read each
icon’s label. Press **OK** again to use the action you want.

- **Silent camera.** Choose **Turn on audio**. For future sessions, check
  **Settings → Cameras & playback → Start live video muted**. A saved video-only
  choice can also leave the camera silent. [Reset the choice](#camera-video-formats)
  and check whether the stream carries audio. Opah can play camera sound
  through the TV. Two-way talk is unavailable.
- **Distorted picture.** Choose **Fit video to screen** to restore the camera’s
  proportions. **Stretch video to screen** fills the available space. Opah
  remembers this for each camera’s preview and live video.

## Camera groups and controls

**One camera works, but a group stutters.** Try two cameras before adding a
third or fourth. Groups are muted and use lower-bandwidth streams when
available. If one camera fails, choose **Retry** for that camera. The others
can keep playing.

**Picture-in-picture is missing.** It needs a TV that supports the feature
and runs Android TV 14 or newer. Try one live camera on the standard connection
or a two-camera view with both cameras playing.

**Birdseye is missing.** Frigate needs a working Birdseye stream. The combined
picture requires full camera access and can disappear when a local privacy
lock hides a camera. Try a saved view of the cameras you can see.

**Camera controls are missing.** Hold **OK** on the camera and look for
**Camera controls**. Movement, zoom, focus and saved positions depend on
what Frigate and the camera report. Physical pan, tilt and zoom (PTZ) cameras
still need testing with Opah.

## Activity playback

**Can’t find the moment you saw?** In **Activity → History**, pick the
camera and choose **Date & time**. Use the TV’s local time. Check **Earlier**
and **Later** for nearby hours. If the hour is empty, check whether Frigate
has a recording for that camera and time.

- **30 seconds earlier** needs a recording of that moment. When the short
  replay ends, Opah returns to live video.
- During recorded playback, focus the timeline and press **Left** or **Right**
  to move 10 seconds. **Back** returns to the Activity list with your filters.
- On a supported Frigate 0.18 server, choose **Switch camera at this time** to
  compare footage. If that camera has a gap, you can stay on the current camera
  or choose **Play next recording**. **Share time** creates a Frigate link
  that requires access to the camera. **Export range** saves the selected
  footage to Frigate.
- **Next activity** follows the list or queue you opened. It skips missing
  recordings and stops at the end. **Highlights** looks back up to 24 hours
  the first time and up to seven days after that.

## Activity search

**Search unavailable** in **Activity → Search**? Frigate needs
[Semantic Search](https://docs.frigate.video/configuration/semantic_search/)
enabled and ready. Check the message for an account restriction. While you
wait, [browse History](#activity-playback) by camera and hour.

**No matching activity?** Choose **Filters → Clear filters**, then
**Search activity**. Try a short description like `red car`. Search looks
for objects Frigate tracked.
If search was just enabled, older objects may still need indexing in Frigate.
A written summary appears only when Frigate has created one for that activity.

**Want to look for similar cars?** Open an activity with a detected
object and choose **Find similar activity**. Refreshing or changing filters
keeps the starting object. Choose **Search with these filters** to apply them.
Typing a description starts a new text search.
Losing access to the starting camera clears the similarity search.

## Clips and Incidents

- **Save failed or you’re unsure it finished.** Look in [Clips](screenshots.md#clips)
  before trying again, especially after saving several angles. Wait for
  **Saving** to finish. If playback still fails, try the same clip in Frigate.
- **Share recording fails.** The TV needs an app that accepts MP4 video.
  Opah can share files up to 512 MiB. For a larger clip, use Frigate directly.
- **An action is missing.** Incidents, **Save all camera angles**, Modes,
  on-demand recording and **Find motion near here** need a compatible Frigate
  0.18 server. Saving multiple angles also needs more than one visible camera.
  On 0.18, renaming or deleting clips, creating or changing Incidents, switching
  Modes and starting on-demand recording require administrator access.

**Deleting an incident?** Choose **Delete incident only** to keep its recordings.
**Delete incident and recordings** permanently removes those clips from Frigate.

## TV alerts and Monitor Mode

**No alerts over your show?** Open **Settings → Notifications**.

1. Choose **Resume notifications** if paused. Missed alerts aren’t replayed.
   In **Frigate alerts**, check that **TV alerts** is on.
2. In **TV pop-ups**, set **Display time** above **Off**, check
   **Allow TV pop-ups** and choose **Preview a TV pop-up**. This sample
   checks the display. It can work even when Frigate is disconnected.
3. If the sample fails, check **Android notification settings**. On Android
   13 and newer, allow notifications. Check whether Android has blocked a
   Frigate notification channel.
4. If the sample works, check [which activity and hours you chose](#choose-which-camera-alerts-reach-the-tv).
   An active snooze can silence an otherwise matching alert. Some TVs delay
   background alerts after restarting. [Troubleshoot Home Assistant messages](home-assistant.md#if-messages-do-not-appear)

**Monitor shows still pictures.** In **Calm**, that’s expected between alerts.
Monitor brings one camera live at a time. Sound starts off. For several
continuous live pictures, open a [camera group](#camera-groups-and-controls).

**The TV goes to sleep.** Opah keeps the screen awake while you watch a
camera, saved view or recording. In Monitor, if you see **Allow sleep**,
press **OK** on it so it reads **Stay awake** for this session.
**Timer** controls when Monitor exits. It cycles through **Never**,
30, 60 and 120 minutes. The TV’s own power settings can still put it in standby.

### Choose which camera alerts reach the TV

Want a notification when a person reaches the front entry during the evening?

1. Open **Settings → Notifications → Frigate alerts**. Under **Which activity**,
   choose **Custom**, then open **Customize Frigate alerts → Activity**.
2. Choose **Important alerts**, **Detections**, or both. Under **Cameras**,
   select your entry camera. Under **Object labels**, select **Person**.
   Labels appear after the TV has seen them in recent activity.
   A notification has to match the camera, object and activity level you selected.
3. Open **Schedule → Custom daily time**. Set the hours when you **want to
   receive** these alerts, such as 6 PM to 10 PM. Choose **Always** to receive
   matching alerts throughout the day.

The **Activity** tab offers zones, recognized identities and license plates
when the TV has seen those details. You can also limit alerts to a Frigate
Mode. An **AI threat level** filter needs Frigate AI review summaries.

For a one-time break from camera alerts, find **Snooze** on the **Schedule** tab and
choose **15 minutes**, **1 hour** or **Until tomorrow**. With a Frigate Mode
active, you can choose **Until mode changes**. **Clear snooze** resumes camera
alerts early. [Pause both camera alerts and Home Assistant messages](screenshots.md#optional-tv-notifications)

## Reading and navigating the interface

In **Settings**, press **Right** to enter a category. Use **Up** and **Down**
to scroll and **Back** to leave a page or close a dialog. Under **Appearance**, try
**High contrast**, **Reduce motion** or **Reduce transparency**. The TV’s text
size also affects Opah.

Choose **System**, **Dark** or **Light** for a ready-made theme. For your
own colors, choose **Customize theme** and select a palette. Under
**Fine-tune colors**, press **Left** or **Right** to adjust the accent or
background. The preview shows your choice. If you switch themes later,
**Use saved custom theme** brings your colors back.

## Network setup

If you manage the server, check which connection the TV can reach.

| What you see | What to check |
| --- | --- |
| No sign-in or previews | The [Frigate sign-in address](https://docs.frigate.video/configuration/authentication/), usually HTTPS on port `8971`. |
| Previews work but standard live video fails on every camera | Frigate’s [live video service](https://docs.frigate.video/configuration/restream/) (RTSP), usually on port `8554`. |
| Only the [other connection](#another-live-connection) fails | The live video WebSocket through the saved Frigate address. |

If live video uses a different local address or port, open **Settings →
Connections → Frigate → Advanced → Change live video route**. During first
setup, use **Advanced live video options**. Keep the live video service
inside your trusted network.

Use a signed-in account whenever possible. **Connect without signing in**
is for an existing trusted private setup, including a reverse proxy on a
custom port. Opah selects it automatically for port `5000`. Frigate grants
administrator access on its internal port without account restrictions.
Never expose it to the internet.

The [other live connection](#another-live-connection) can use local HTTP
for a saved private connection without sign-in. This is unencrypted and
Frigate account restrictions don’t apply. Opah checks that the destination
stays private, even for a `.local` name. [Privacy and security](security-model.md)

## Tested versions

| Your setup | What to expect in Opah 0.8.0 |
| --- | --- |
| Android TV or Google TV | Android 7.0 or newer. The main test device was a 2024 onn. 4K Pro running Android 14. |
| Frigate 0.17.2 | Tested stable release. [Some actions](#clips-and-incidents) require 0.18. Other 0.17 builds are unverified. |
| Frigate 0.18.2 (`cfa08c5`) | Tested sign-in, camera discovery, live and recorded video, visual search and live updates for permitted cameras. |
| Frigate 0.18.0 and 0.18.4 | Individual release checks covered native Explore save on 0.18.0 and History, exports, authenticated proxy sign-in and chat on 0.18.4. Available features depend on your account and server configuration. |
| Other compatible 0.18 builds | Browsing and live updates can work without an exact build match. Individual features still depend on configuration and permissions. |

Opah 0.7.0 could miss TV alerts and automatic Monitor updates on Frigate
0.18.2. [Update Opah](installation.md#update-opah) if you still use that
combination. The fix shipped in 0.7.1. Other Frigate version families are
unsupported by Opah 0.8.0.

<details>
<summary><strong>What has been checked on a TV?</strong></summary>

- TV checks include H.264, H.265 on compatible hardware, Birdseye, Activity,
  Highlights, two- and four-camera views, interactive TV alerts and recording
  previews. Frigate 0.18.0 RC1 (`a745070`) also had earlier checks for camera
  browsing, Activity, Clips and Monitor.
- Signed-in HTTPS live video was checked with Frigate 0.18.2. Local HTTP
  and automatic recovery used simulated servers on the onn. 4K Pro. The TV
  received real Home Assistant messages and sent PIN-protected button responses.
- Automated checks also cover clip actions, Modes, motion search, Incidents,
  Monitor, playback recovery and Home Assistant pictures and reconnection.
  Long Monitor sessions and the full range of TV video hardware still need
  more testing.
- The [Philips connection](https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/issues/21)
  and [video size](https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/issues/22)
  reports on the 58PUS8505/12 and the [Chromecast report](https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/issues/23)
  still need confirmation on those devices.

</details>

## Report a compatibility problem

[Search existing issues](https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/issues)
or [report a bug](https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/issues/new?template=bug_report.yml).
Include the TV model, Android, Opah and Frigate versions, the steps you took
and what happened. For video problems, include the format, resolution and
which checks worked. Mention whether the other connection was available
and whether automatic recovery was on.

Issues are public. Leave out camera names, pictures, passwords, addresses,
configuration files, diagnostic screenshots and raw logs.
[Report security problems privately](https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/security/advisories/new).
