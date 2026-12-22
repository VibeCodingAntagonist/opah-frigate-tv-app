<a id="opah-074-interface-gallery"></a>

# Using Opah with your TV remote

**Opah 0.8.0** · [Install Opah](installation.md) · [Fix a problem](compatibility.md) · [Protect a shared TV](security-model.md)

The doorbell rang while you were watching a movie. You can check the
front door, see who pulled into the driveway and keep both recordings
together. Here’s how it looks on the TV.

| I want to… | Start here |
| --- | --- |
| See the door now or rewind a few seconds | [Cameras](#cameras-and-navigation) · [Playback](#playback) |
| Open one camera with a remote button or automation | [Open a camera by link](#open-a-camera-by-link) |
| Find out who came by earlier | [Activity](#activity) |
| Keep a recording or put two angles together | [Clips and incidents](#clips) |
| Watch the door and driveway together | [Camera views and Monitor](#cameras-and-live-views) |
| See an alert over my movie | [TV alerts and Home Assistant](#optional-tv-notifications) |
| Connect a service or check a connection | [Guided setup](#connections-and-guided-setup) · [Reconnecting](#start-and-connection-states) |
| Change the look of Opah or check the server | [Settings](#settings-and-updates) · [Server](#server) |

*All 38 screenshots use fictional data and generated camera scenes.
Select an image to see it full size. The options you see depend on your
TV, server version, account and [privacy choices](security-model.md).*

## Cameras and navigation

![The Cameras grid with Front Entry selected and Driveway nearby](screenshots/04-home.png)

The tiles are still pictures that refresh. Highlight **Front Entry** and
press **OK** to watch live. Hold **OK** on a tile to **Refresh preview**,
**Pin as favorite** or move a favorite earlier in the row.

Press **Left** from the grid’s left edge to reach **Activity**, **Clips**
and **Settings**. In Settings, press **Right** to enter the selected page.

<details>
<summary>See the menu and learn what hiding a camera does</summary>

![The open side menu names Cameras, Activity, Clips and Settings](screenshots/05-navigation-expanded.png)

**Hide from Cameras** tidies the grid. Anyone with access can still reach
that camera elsewhere. Use [Private cameras](security-model.md#in-everyday-terms)
to require a PIN. **Restore** on Cameras brings hidden tiles back and
resets your pinned favorites, including pinned views.

</details>

### Open a camera by link

Give the front door its own remote button, or have an automation open it
on this TV. First connect Opah to Frigate and check that you can play the
camera from **Cameras**.

1. Open **Settings → Cameras & playback → Troubleshoot playback → Playback
   diagnostics**. Find the camera and read **Camera ID** under its name. In
   [the example screen](screenshots/16-diagnostics.png), **Front Entry** has
   the ID `entry`.
2. In a button mapper or automation that can open a URL on the TV, set the
   URL to `opah://live/entry`. Replace `entry` with your camera ID, keeping
   its spelling and capitalization. The link uses Opah’s saved connection.
3. Return to the TV’s Home screen and press the assigned button or run the
   automation. Opah should open directly to that camera’s live picture.

If Opah says **That camera is not available for this Frigate account**,
check the ID and the cameras that account can see. For a PIN-protected
camera, open Opah, unlock the camera and select it there.
[Shared-TV privacy](security-model.md#lock-a-camera-on-this-tv)

<details>
<summary>My automation asks for an Android intent</summary>

Use the action `android.intent.action.VIEW` and the camera link as the
data URI. If the tool asks for a package, enter `app.opah.tv`. An app
that launches an explicit activity can also target
`app.opah.tv.MainActivity` in that package and pass the camera ID as a
string extra named `app.opah.tv.extra.CAMERA_NAME`.

</details>

## Playback

![A live camera with the playback controls open along the bottom of the picture](screenshots/10-live-playback.png)

**Just missed the visitor?** Press **OK** to bring up hidden controls.
Choose **30 seconds earlier**. If Frigate recorded that moment, the short
replay ends back at live video. For an earlier time, use [History](#activity).

To check the next camera while watching live, show the controls and move
to **Next** or **Previous**. The label names the camera you’ll open.

On Frigate 0.18, use the **Video stream** gear when your camera offers
multiple streams. **Playing** marks the stream you’re watching. Open the
gear again to switch back. The choice applies while you watch that camera.

**Back** hides visible controls. Press **Back** again to leave standard
playback. [Another live connection](compatibility.md#another-live-connection)
has its own controls and exits directly when no dialog is open.

<details>
<summary>Save a picture or start recording now</summary>

During live video, press **OK** to show the controls. Move along the row
to **Share snapshot** and choose the TV app that should receive the still
image. Check what’s in the picture and who can see it before sharing.

With administrator access on a compatible Frigate 0.18 server, choose
**Start recording** to capture what’s happening. Choose **Stop recording**
when you’re finished.

</details>

<details>
<summary>Move through a recording or keep the door in the corner of the TV</summary>

On a recording, move to the timeline and use **Left** or **Right** to jump
10 seconds. Choose **Next activity** when available to move to the next
recording in the list you opened.

![Recorded video showing the timeline, playback position and seek controls](screenshots/11-recorded-playback.png)

On supported TVs running Android TV 14 or newer, choose **Picture-in-picture**
during live playback. Switch back to your movie. To keep a two-camera view
in the corner, wait for both cameras to start playing first.

![Front Entry playing in a small window at the lower right of the demonstration screen](screenshots/17-picture-in-picture.png)

</details>

## Activity

**Which camera saw the visitor?** Open **Activity → New** and highlight
the **Front Entry** item. The panel on the right shows what Frigate
detected. Press **Right** to reach the actions, then choose **Play recording**.
Press **Left** to return to the list.

![A person at Front Entry and a car in the driveway appear in New, with Play recording selected](screenshots/09-review-detail.png)

**Mark reviewed** moves an item to **Reviewed**. You can mark it unreviewed
again. To change how Opah marks watched items, choose **Options → Mark
after playback** or **Mark manually**.

To catch up on just one camera, choose **New → Filter → Camera** and pick
the camera. **Filter → Review all new activity** opens the new items
currently shown as a list to work through. Choose **All activity** to leave
that list. If you already know the items, **Mark all reviewed** shows how
many will be updated in Frigate and asks you to confirm.

**Want to keep the video?** Press **Right** on the item and move **Down**
to **Save recording**. If you want the driveway too, choose [**Save all
camera angles**](#clips) instead. It includes the starting camera.

| What you remember | Where to look |
| --- | --- |
| “It happened around ten.” | **Activity → History**. Choose a camera and **Date & time** in the TV’s time zone. Try **Earlier** or **Later** if that hour is empty. |
| “There was a car.” | **Activity → Search**. Enter `car` and play a result. [Frigate search must be available and ready.](compatibility.md#activity-search) |
| “I’ve seen that person before.” | On an item with a detected object, choose **Find similar activity**. The results are visual matches. Check the recordings to decide for yourself. |
| “Something moved by the gate.” | On supported Frigate 0.18 servers, select a recorded period in **History**, then **Find motion near here**. Pick the part of the picture that covers the gate and choose **Find motion**. Select a match to open History at that time. |
| “What happened since I last watched?” | When **Highlights** appears on **Cameras**, choose **Play highlights** to watch a sequence or **Review as a list** to choose individual items. **Dismiss this summary** clears the briefing on this TV. The items keep their review status in Frigate. |

<details>
<summary>Compare New, History, Search and visual matches</summary>

![New activity with a filter for narrowing the list to a camera or time](screenshots/08-review.png)

![History showing the selected camera and which periods have recordings](screenshots/19-activity-history.png)

Each hour in **History** is split into 15-minute periods. Choose one labeled
**Recording available**, then **Play this period**. To keep the available
footage from that period, choose **Save recording** in the player. You’ll
find it under **Clips → Recordings**.

On supported Frigate 0.18 servers, choose **Switch camera at this time**
while a History recording is open. If the second camera has a gap, stay at
the selected time or choose **Play next recording**. Use **Share time** to
send the moment to someone with access, or **Export range** to save a
section of the recording.

![A search for car returns a Driveway result at 10:38 AM](screenshots/20-activity-search.png)

Use **Ideas** for suggested searches or **Recent** to run a previous search
again. To narrow a result, open **Filters**. Alongside camera and time,
you may see **Recognized** for a name or **License plate** for a plate
Frigate reported. Choose **Search with these filters** to see the matches.

**Similar to…** shows the starting item. Change the filters to narrow
the matches, or enter a description to start a new text search.

![Search results with Similar to Person identifying the starting item](screenshots/37-similar-activity.png)

</details>

## Clips

![Clips lists Front Entry package and Driveway visitor, both saved at 11:37 AM](screenshots/22-saved-recordings.png)

**Clips → Recordings** holds the videos you saved on the Frigate server.
Choose a recording and press **OK** to play it. If it still says **Saving**,
give Frigate time to finish and choose **Refresh**.

**Want both sides of the delivery?** If your Frigate 0.18 server supports
it and the event has a recording, open the Front Entry item in **Activity**.
Press **Right**, then **Down** to **Save all camera angles**. Add Driveway
and select **Save 2 angles**. Check **Clips** before repeating a save if you lost the connection.

<details>
<summary>Group recordings into an incident or share a copy</summary>

An incident keeps related recordings together. On a compatible Frigate
0.18 server with administrator access, open **Clips → New incident**.
Give it a name and an optional description. The new group starts empty.

Under **Recordings**, press **Right** on a recording, choose **Add to incident** and
pick that incident. Repeat for the other recording. For a recording already
in a group, choose **Change incident**. To remove it from the group and
keep the video, choose **No incident**.

![Clips on the Incidents tab with two recordings grouped together](screenshots/23-incidents.png)

- With administrator access on a compatible Frigate 0.18 server, open
  **Recordings**, highlight a clip and press **Right**. Choose **Rename**
  to give it a clearer name or **Delete recording** to remove it from
  Frigate after confirmation.
- Choose **Share recording** to send a copy to a compatible app on the TV.
  Check the picture and destination first. [What happens to shared video](security-model.md#information-kept-on-the-tv)
- To ungroup recordings, choose **Delete incident only**. **Delete incident
  and recordings** also removes the videos from Frigate. Deletion is permanent.

</details>

## Cameras and live views

**Two cameras, one screen.** On **Cameras**, choose **New view**. The
picker starts with **0 selected**. Highlight **Front Entry** and press
**OK**, then do the same for **Driveway**. **Next: name this view** becomes
available once you’ve selected two cameras. You can include up to four.

![Create camera view before any cameras are selected, with Front Entry focused and Next dimmed](screenshots/06-cameras.png)

Choose **Next: name this view**, enter a name like `Outside` and choose
**Save view**. Open **Views** and select your view.
The cameras play together, muted. Try two first if your TV struggles with four.

![The Outside view with four camera tiles labeled Preview and a Monitor mode button](screenshots/21-camera-group-view.png)

Already have camera groups in Frigate? Open **Cameras → Views** and
choose the group by name. If it contains more than four cameras, select
two to four, then **Watch**. A view tile uses its first camera as its
cover picture. Opening it shows the cameras together.

To start here each time, choose **Settings → Cameras & playback → Open
Opah to** and select the view. You can choose a single camera instead.

### Monitor

With two to four cameras available, choose **Monitor** on **Cameras** to start
in **Calm**. If you have more cameras, select two to four and choose
**Start Monitor mode**. To use an existing view,
hold **OK** on it and choose **Start Monitor mode**.

| Preset | What you’ll see |
| --- | --- |
| **Fixed** | Keep the still grid on screen without automatic switches. |
| **Calm** | See still previews until an alert brings one camera live, then return to the grid. |
| **Active** | Bring detections forward as well as alerts. |
| **Patrol** | Cycle through still previews and bring detections and alerts live. |

![Monitor showing a quiet grid of previews and controls for the current session](screenshots/26-monitor.png)

To check one camera now, highlight its picture in the grid and press
**OK**. Monitor brings it live temporarily, then resumes the preset.
Sound starts off. Choose **Audio off** to turn on sound for the live
camera when available.

If you see **Allow sleep**, press **OK** on it to switch to **Stay awake**
for this session. **Timer** ends Monitor after 30, 60 or 120 minutes.
Choose **Never** to leave it running.
Your TV’s own power settings can still put it in standby.

<details>
<summary>See Birdseye and camera controls</summary>

**Birdseye** is a combined picture made by Frigate. It needs a playable
Birdseye stream and access to all the cameras it can show.
[Why a view may be missing](compatibility.md#camera-groups-and-controls)

![Birdseye combining four camera pictures into a single video](screenshots/07-birdseye.png)

For a compatible movable camera, hold **OK** on its preview and choose
**Camera controls**. Available controls depend on the camera and your
access. Physical camera testing is still pending.

![Example movement, zoom and preset controls for a fictional camera](screenshots/24-camera-controls.png)

</details>

## Optional TV notifications

[Turn on TV alerts](installation.md#optional-tv-alerts) to see activity
over other apps. Normally your remote keeps controlling your show.

![A Front Entry alert offers Watch recording, Live camera and Snooze 15 min](screenshots/34-interactive-alert.png)

To act on the pop-up, open **Settings → Notifications → Frigate alerts
→ Customize Frigate alerts → Preview**. Turn on **Interactive Frigate alerts**.
When an alert appears, press **Down**, move with **Left** or **Right**, then
press **OK**. **Back** closes the alert.

- **Snooze 15 min** quiets that camera.
- To get alerts for a particular camera, time of day or kind of activity,
  [choose which Frigate alerts reach the TV](compatibility.md#choose-which-camera-alerts-reach-the-tv).
- **Settings → Notifications → Pause all notifications** quiets Frigate and
  Home Assistant for 15 minutes or 1 hour. Choose **Resume notifications**
  to end it early. Paused messages won’t replay.

<details>
<summary>Watch a recording inside an alert or answer a Home Assistant message</summary>

With interactive alerts on, choose **Photo and details** and enable
**Recording previews in alerts** under **Preview**. When **Preview recording**
appears, select it. The clip starts muted. [Check what other viewers can see](security-model.md)

![Front Entry recording preview with pause, sound and playback controls over the Watching TV demo screen](screenshots/36-recording-preview.png)

A [Home Assistant automation](home-assistant.md#pictures-and-buttons) can offer
**Remind me later**. Choose **Send request** to confirm. The automation decides
when to send the next message.

![A fictional laundry message offers two responses](screenshots/35-home-assistant-message.png)

![The shared notification pause screen with options for a short break](screenshots/33-notification-pause.png)

</details>

## Connections and guided setup

Open **Settings → Connections** to add a service. If something stopped
working, choose **Check setup** first. Look for **Needs attention** beside
the affected service and use its management option before checking again.

![Check setup shows a Frigate connection and a connected Home Assistant service with messages off](screenshots/30-connection-checks.png)

<details>
<summary>Walk through setup and privacy choices</summary>

If you left partway through, choose **Resume setup**. Once both services
are saved and setup is complete, select either service directly.

[Set up Frigate](installation.md#connect-to-frigate) or
[connect Home Assistant](home-assistant.md#connect-your-tv). Each connection
can be saved separately. **Both** lets you choose which one to do first.

![Connections with Frigate, Home Assistant, Guided setup and Check setup](screenshots/27-connections.png)

![Choose services with Frigate, Home Assistant and Both available](screenshots/28-guided-setup.png)

![Home Assistant setup with fields for the server address and TV name](screenshots/31-home-assistant-setup.png)

![Choose privacy with text-only alerts, hidden message details and PIN options](screenshots/29-setup-privacy.png)

![Home Assistant message settings separate details, pictures and response buttons](screenshots/32-home-assistant-options.png)

</details>

## Start and connection states

<details>
<summary>What if Opah can’t reconnect?</summary>

Wait while Opah contacts the saved server. If the connection fails, check
that the server is reachable from the TV’s network before trying again.

![Opah connecting to the saved server](screenshots/01-connecting.png)

![A failed connection with options to retry or change the connection](screenshots/03-connection-recovery.png)

Choose **Change connection** to correct the saved address or sign-in options.
[What the connection choices mean](installation.md#connect-to-frigate)

![Frigate connection settings showing the saved server, account and Change connection](screenshots/02-connection-setup.png)

</details>

## Settings and updates

<details>
<summary>Change the theme, lock a camera or check for updates</summary>

Use **Settings → Appearance** to try **High contrast**, **Reduce motion**
or **Reduce transparency**. Choose a custom theme to adjust colors.

![Custom theme with a sample color and preview](screenshots/15-custom-theme.png)

Use **Settings → Privacy** to [choose what the PIN protects](security-model.md#in-everyday-terms).

![Privacy settings offering Create PIN and explaining that the PIN has four to eight digits](screenshots/14-settings.png)

Find the installed version under **Settings → About & updates**.
[How to update](installation.md#update-opah)

![About and updates showing the installed version and update status](screenshots/25-update.png)

</details>

<details>
<summary>Investigate a camera that won’t play</summary>

Open **Settings → Cameras & playback → Troubleshoot playback**.
Start with [Check camera compatibility](compatibility.md#camera-video-formats).
**Playback diagnostics** shows the stream and the limits the TV reports.

![Troubleshoot playback with automatic connection recovery turned off](screenshots/38-playback-settings.png)

![Playback diagnostics showing example stream and decoder information](screenshots/16-diagnostics.png)

</details>

## Server

<details>
<summary>Check how busy Frigate is and how much space recordings use</summary>

With Frigate connected, open **Settings → Connections → Frigate → Server info**. **Performance** shows the
workload Frigate reports. **Storage** shows recording space on the server.
To fix a connection, open **Settings → Connections**.

**Mode** on **Cameras** is a separate control available on supported Frigate
0.18 setups. An administrator who changes it changes how Frigate operates
for everyone. To reverse a recent change, look for **Undo last mode change**.
[Monitor presets](#monitor) affect viewing on this TV.

![Performance showing example Frigate and camera workload figures](screenshots/12-information-performance.png)

![Storage showing recording space used on the Frigate server](screenshots/13-information-storage.png)

</details>

## About

<details>
<summary>Find the project information on your TV</summary>

Open **Settings → About & updates → Project information** for privacy
information, credits and disclosures.

![Opah’s project information and disclosures on the TV](screenshots/18-about.png)

</details>

[Back to the guide](#using-opah-with-your-tv-remote) · [Opah](../README.md) · [Help with your TV](compatibility.md)
