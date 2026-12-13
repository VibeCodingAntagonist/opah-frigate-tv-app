<h1 align="center"><img src="app/src/main/res/drawable-nodpi/opah_brand_mark.png" width="58" align="middle" alt=""> Opah</h1>

<p align="center">
  <strong>Your Frigate cameras on Android TV and Google TV</strong><br>
  Watch live, jump back 30 seconds or play last night’s highlights with your TV remote.
</p>

<p align="center">
  <strong><a href="#install-opah">Install on your TV</a></strong> ·
  <a href="https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/releases/latest/download/opah-latest.apk">Download APK</a> ·
  <a href="docs/screenshots.md">Screenshots</a> ·
  <a href="CHANGELOG.md">What’s new</a> ·
  <a href="#help-and-updates">Help</a>
</p>

![Opah’s Cameras screen with Front Entry selected, a garden and a car in the driveway](docs/screenshots/04-home.png)

<details>
<summary><strong>When did that car pull in?</strong> See how to find out</summary>

From the left edge of the camera grid, press **Left** to open the menu.
Choose **Activity → Search** and enter `car`.
[Search needs to be enabled in Frigate](docs/compatibility.md#activity-search).

![A search for car finds a Driveway recording at 10:38 AM with an option to play it](docs/screenshots/20-activity-search.png)

The driveway camera spotted the car at **10:38 AM**. Choose **Play recording**
to check. Already parked? Choose **Open recording history** to look earlier.

Without search, open **Activity → History**, choose the driveway camera
and use **Date & time** to browse the hours Frigate recorded.

</details>

*The screenshots use fictional camera scenes and sample data.*

## Install Opah

You’ll need **Android TV or Google TV running Android 7.0 or newer**.
For camera viewing, you’ll also need [Frigate](https://frigate.video/)
already set up and reachable from the TV. Frigate records your cameras.
Opah plays the video directly from your server.

Opah works with Frigate 0.17.2 and compatible 0.18 releases.
[See tested versions and video formats](docs/compatibility.md#tested-versions).

- **On the TV**, install [Downloader by AFTVnews](https://play.google.com/store/apps/details?id=com.esaba.downloader)
  from Google Play. Enter **`3189576`** in Downloader and choose **Go**.
- **On a phone or computer**, [download the Opah installation file (APK)][apk].
  Copy it to the TV using a USB drive or a file transfer app, then open it there.

Both methods get the same installation file from GitHub. If Android asks,
let Downloader or your file manager install apps. Choose **Install** and
open **Opah**. [Step-by-step installation guide](docs/installation.md)

**Only want Home Assistant messages?** Choose **Home Assistant** on the first
screen and [connect your TV](docs/home-assistant.md#connect-your-tv).
You can skip Frigate entirely.

### Watch your first camera

On a shared TV, sign in with a Frigate account that can see only the cameras
you want to share. Under **Settings → Privacy**, you can also lock individual
cameras with a PIN. [What the PIN protects](docs/security-model.md#in-everyday-terms)

1. On **Choose services**, select **Frigate**, then **Continue**.
2. Enter your usual Frigate web address (preferably `https://`), username
   and password. Choose **Sign in and save**.
3. Follow the prompts for notifications and privacy. You can leave alerts
   off. Finish setup with **View cameras**.
4. Highlight a camera preview and press **OK** to watch live in full screen.
   Hold **OK** on a preview for options like **Pin as favorite**.

**Just missed something?** Press **OK** if the controls are hidden, then
choose **30 seconds earlier**. If Frigate recorded that moment, Opah plays
it back and returns to live video automatically.

**Been away all day?** When **Highlights** appears on **Cameras**, choose
**Play highlights** to watch recent recordings in sequence. To keep a
moment from **Activity**, choose **Save recording**. Frigate saves it on
your server. Open [Clips](docs/screenshots.md#clips) to replay it.

### Open a camera from a remote button or automation

If your TV’s button mapper or home automation app can open a link on the TV,
give it `opah://live/entry` to open the camera whose Frigate ID is `entry`.
One press from the TV’s Home screen takes you straight to its live picture.
[Find your camera ID and set up the shortcut](docs/screenshots.md#open-a-camera-by-link).

## While you’re watching TV

**Waiting for someone?** On supported TVs running Android TV 14 or newer,
open the live camera, choose **Picture-in-picture** from the playback
controls and switch back to your show. The [camera stays in the corner](docs/screenshots/17-picture-in-picture.png).

**Prefer a heads-up?** In **Settings → Notifications → Frigate alerts**,
turn on **TV alerts**. Allow TV pop-ups when prompted. By default, the
remote keeps controlling your show.

To respond with the remote, open **Customize Frigate alerts → Preview**
and turn on **Interactive Frigate alerts**. Press **Down** on an alert to
watch a recording, open the live camera or snooze that camera for 15 minutes.
Choose with **Left** or **Right**, press **OK** to confirm or **Back** to close.

<p align="center">
  <img src="docs/screenshots/34-interactive-alert.png" width="640" alt="An interactive Front Entry alert offers Watch recording, Live camera and Snooze 15 min">
</p>

<details>
<summary>How do I play a recording inside the pop-up?</summary>

With interactive alerts on, choose **Photo and details** under
**Customize Frigate alerts → Preview** and turn on
**Recording previews in alerts**. When **Preview recording** appears,
select it to [watch the clip in the pop-up](docs/screenshots/36-recording-preview.png).
It starts muted so you can still hear your show.

</details>

**Home Assistant** can [tell you when the laundry is done](docs/home-assistant.md#send-a-message).
Your automation can [offer a “Remind me later” button](docs/home-assistant.md#pictures-and-buttons).
Select it and confirm with **Send request** so the automation can schedule
another reminder. Message details and buttons are off by default.

## When the TV is your camera monitor

- **Watch several cameras live.** On **Cameras**, choose **New view** and
  save two to four cameras together. Group views are muted. Try fewer
  cameras if playback gets choppy.
- **Watch for activity.** Open **Monitor** and choose **Calm**. You’ll see
  a grid of still previews. When Frigate raises an alert, Opah switches to
  live video from that camera, then returns to the grid.
- **Start with your favorite view.** In **Settings → Cameras & playback**,
  choose **Open Opah to** and pick a camera, a saved view or **Last viewed**.

## Help and updates

- **First sign-in failed?** Follow the [connection guide](docs/installation.md#connect-to-frigate).
  If a saved connection stopped working, open **Settings → Connections → Check setup**.
- **Previews work but live video won’t play?** Start with
  [Check camera compatibility](docs/compatibility.md#camera-video-formats).
- **Ready to update?** Open **Settings → About & updates**.
  [Update instructions](docs/installation.md#update-opah)

[Search existing issues][issues] or [report a bug][bug]. Include your TV
model, software versions and the steps that led to the problem. Issues are
public. Leave out passwords, server addresses, camera names, images and raw
logs. [Report security problems privately][security].

## About Opah

Does something take too many presses on the remote? [Suggest a shortcut][feature]
or [help improve the app](CONTRIBUTING.md). Opah is open source under the
[Apache License 2.0](LICENSE).

Opah is an independent community project and is not affiliated with, sponsored
by, endorsed by, or supported by Frigate, Inc. Frigate and Frigate NVR are
trademarks of Frigate, Inc. Opah uses these names to describe compatibility.

[apk]: https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/releases/latest/download/opah-latest.apk
[issues]: https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/issues
[bug]: https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/issues/new?template=bug_report.yml
[feature]: https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/issues/new?template=feature_request.yml
[security]: https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/security/advisories/new
