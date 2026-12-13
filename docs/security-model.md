# Privacy and security

**Opah 0.7.4** · [Lock a camera](#lock-a-camera-on-this-tv) · [Limit alerts](#alerts-notification-pause-and-guided-setup) · [Protect Home Assistant buttons](#home-assistant-notifications) · [Remove a connection](#remove-a-connection) · [What Opah saves](#information-kept-on-the-tv)

## In everyday terms

Want everyone to see the driveway but keep the nursery private?
Decide what the living room TV should be able to show.

- **Driveway only.** Give the TV its own [Frigate account](https://docs.frigate.video/configuration/authentication/)
  with a custom role limited to the driveway. Frigate’s standard *viewer*
  role can see every camera.
- **Both cameras, with a PIN for the nursery.** Give the TV’s account
  access to both. Then lock the nursery in Opah.

### Lock a camera on this TV

1. Open **Settings → Privacy → Create PIN**. Enter 4 to 8 digits and repeat
   them. Avoid repeated digits and simple sequences. If you already have a
   PIN, open **Settings → Privacy** and continue below.
2. Under **Protected areas**, turn on **Private cameras**. Choose
   **Unlock to edit** first if the switches are dimmed. Consider turning on
   **Settings** too.
3. Go back to **Privacy → Private cameras**. Select the nursery camera.
4. Go back to **Privacy → Manage PIN → Lock now**. Return to **Cameras**.
   You should see the driveway and no nursery preview.

**Still visible?** Check both switches in steps 2 and 3.
**Hide from Cameras** only tidies the grid. Anyone using the remote
can restore that tile.

**To watch again**, open **Settings** and enter your PIN. If Settings
opens without asking, choose **Privacy → Manage PIN → Unlock to edit**.
This also restores saved views hidden because they include a locked camera.

### What else can I lock?

**Create PIN** starts with no protected areas selected. If you chose
**Protect settings with a PIN** during guided setup, **Settings** is
already selected. Review **Settings → Privacy → Protected areas**.

| To protect this activity | Turn on |
| --- | --- |
| Changing settings or managing saved connections | **Settings** |
| Browsing past activity and recordings | **Activity, history, and search** |
| Opening saved clips or incidents | **Clips and incidents** |
| Changing a Frigate mode or saving a recording | **Administrative changes** |
| Deleting a saved view or forgetting a server | **Delete and destructive actions** |
| Responding to a Home Assistant message | **Require PIN for Home Assistant buttons** |

Unlocking one area normally opens the others for a short time. Home
Assistant buttons have their own [PIN check](#home-assistant-notifications).
Use **Lock now** before handing over the remote. Opah also relocks when
it goes into the background. The PIN applies only to Opah on this TV.
Anyone in the room can still see or photograph what’s on the screen.

**Want to remove the PIN?** Choose **Privacy → Manage PIN → Remove PIN**
and confirm with the current PIN. This removes all Opah PIN locks.
If you get the PIN wrong repeatedly, you’ll need to wait before trying again.

## Alerts, notification pause, and guided setup

**Have company?** In **Settings → Notifications → Pause all notifications**,
choose **15 minutes** or **1 hour**. This clears visible Frigate alerts
and Home Assistant messages, including their buttons. Recordings and
automations continue. Choose **Resume notifications** to finish early.
Opah skips messages from the pause when it resumes.

**Want fewer details while watching a show?** Under **Settings → Notifications**,
open **Frigate alerts → Customize Frigate alerts → Preview**.

- **Text only** skips the picture. People in the room can still read the alert.
- **Blurred photo** obscures the picture on the TV. **Photo and details**
  shows the full preview when access allows it.
- Turn on **Interactive Frigate alerts** to use the remote on a pop-up.
  This starts off. To play a clip in the pop-up, also select **Photo and
  details** and turn on **Recording previews in alerts**. Opah skips
  the preview if viewing the recording would require a PIN.

**TV pop-ups → Display time → Off** still allows Android notifications.
To stop one source, turn off **TV alerts** under **Frigate alerts** or
**Receive notifications** under **Home Assistant messages**.

During [guided setup](installation.md), choose **Apply choices** to enable
the notifications you selected. A sample pop-up uses fictional text.
For a [Home Assistant delivery check](home-assistant.md#send-a-message),
use **Settings → Connections → Check setup**.

## Home Assistant notifications

Even with Settings locked, you can choose **Set up Home Assistant**
for the first sign-in. The Settings lock then protects that connection.

Under **Settings → Notifications → Home Assistant messages**, leave
**Show message details** off for a generic notice. Turning it on allows
people in the room to read the title and message. **Show pictures** and
**Allow automation buttons** each need a separate choice.

- **Pictures follow the TV’s preview privacy.** A new Home Assistant-only
  setup can stay [text-only even with pictures enabled](home-assistant.md#pictures-and-buttons).
  Restricted camera access, private cameras or PIN protection for camera
  or recording areas can keep pictures hidden. These limits apply even
  when a message names a camera you can see.
- **Buttons can change things in your home.** To protect every request,
  turn on **Settings → Privacy → Protected areas → Require PIN for Home
  Assistant buttons**. With it off, individual buttons can still require
  a PIN. Opah hides those buttons if you haven’t set a PIN.
- Check the action before choosing **Send request**. A PIN entered here
  applies only to this request. Closing the pop-up cannot undo a request
  Home Assistant already received.

If the result is uncertain, check Home Assistant before trying again.
Opah sends at most one response per message and never retries it
automatically. [Try a message with a reminder button](home-assistant.md#pictures-and-buttons).

## Remove a connection

Open **Settings → Connections**. Signing out of Frigate leaves Home
Assistant connected.

| Choose | What changes on the TV |
| --- | --- |
| **Frigate → Sign out** | Clears the session and saved password. Keeps the server address, username and live video settings. |
| **Frigate → Forget this server** | Also removes the Frigate connection details and clears local highlights progress for that server. Recordings stay on Frigate. |
| **Home Assistant → Disconnect** | Stops messages and removes the saved Home Assistant sign-in. Opah also asks Home Assistant to revoke it. |

**Giving away the TV?** Forget the Frigate server, disconnect Home
Assistant and [remove Opah](installation.md#remove-opah). Signing out alone
can leave a server that requires no login available when Opah reopens.
If Home Assistant was offline or you no longer have the TV, delete the TV’s
refresh token under [User profile → Security](https://www.home-assistant.io/docs/authentication/#managing-account-access)
in Home Assistant.

## Information kept on the TV

Opah connects directly to the servers you choose. Camera video and
notifications travel without an Opah cloud relay.

| Information | How Opah handles it |
| --- | --- |
| Frigate connection | Opah saves the username, address and live video settings in app preferences. It encrypts the password and session separately for automatic sign-in. |
| Home Assistant connection | Opah keeps a TV identifier and encrypts the address, TV name, registration and sign-in tokens. It never saves your Home Assistant password. |
| PIN | Opah stores a way to check the PIN and records failed attempts. It never saves the digits themselves. |
| Video and pictures | Camera and activity previews use memory. **Save recording** keeps the clip on Frigate. **Share snapshot** and **Share recording** put a JPEG or MP4 in Opah’s cache on the TV. The receiving app can keep its own copy. |
| Viewing and alerts | Opah remembers views, favorites, playback choices, alert rules, snoozes, highlights progress and enough alert history to avoid repeats. |
| Setup and updates | Opah remembers setup steps, service choices and the latest release information. An update downloads only when you choose it. |

[Update checks](installation.md#update-opah) contact GitHub. Opah keeps
Frigate credentials, camera images and recordings out of these requests.

## Keeping the connection safe

Use the usual `https://` sign-in address for each service. If the TV
reports a certificate problem, check the address and certificate before
continuing. **HTTP leaves sign-in information unencrypted.** Opah requires
confirmation for a local HTTP sign-in to Home Assistant.

**Keep live video on a trusted network.** The usual live feed uses a
separate [RTSP connection](https://docs.frigate.video/configuration/restream/).
That feed is unencrypted even when you sign in over HTTPS. Never expose
the live video port or Frigate’s internal service to the internet.

**Connect without signing in** is for existing private connections that
already allow access without a login. Frigate’s internal port `5000`
selects this option automatically. It gives unrestricted access without
account permissions. A local PIN can limit what Opah displays on one TV.
It cannot secure that network address. [Connect using a Frigate account](installation.md#connect-to-frigate).

### Another live connection

**Play using another connection** uses the saved Frigate address for
one camera session. With authenticated HTTPS, it keeps your account and
the TV’s certificate checks. With a supported private HTTP connection
without a login, video remains unencrypted and Opah sends no saved
password or cookies on that route.

Opah checks camera access before playback and periodically while playing.
A change on the server can take time to reach the TV. Playback stops if
the check fails or access is lost. **Home** stops this connection.
Returning requires a fresh check.

**Try another connection automatically** is off by default and resets
when you change the saved connection. It applies the same checks and
cannot switch a signed-in account to anonymous access.
[Check the requirements for Frigate 0.18.2 and later compatible 0.18 releases](compatibility.md#another-live-connection).

## Technical details for security reviewers

<details>
<summary>How Opah stores credentials, checks access and handles temporary data</summary>

- **Storage.** Frigate password and session records, the Home Assistant
  session and the PIN record use AES-256-GCM with keys managed by
  [Android Keystore](https://developer.android.com/privacy-and-security/keystore).
  The PIN verifier uses salted PBKDF2. Retry delays persist across restarts.
  Opah checks for five minutes of inactivity when validating a temporary
  unlock. Use **Lock now** if you’re leaving the screen in view.
- **Backup.** Opah disables Android backup and explicitly excludes its
  Frigate session, Home Assistant session, guided setup, pause settings,
  preference data stores and databases from cloud backup and device transfer
  in its [Android data extraction rules](../app/src/main/res/xml/data_extraction_rules.xml).
- **Local records.** Alert, playback and highlights records use Room.
  Locally keyed identifiers associate records with the relevant account and
  cameras. Choosing **Dismiss this summary** in **Highlights** leaves
  review status in Frigate unchanged. A notification pause stores
  timing information only. If those settings become unreadable,
  notifications stay paused until you resume them.
- **Setup.** Saved progress excludes form credentials and test results.
  A Frigate credential check uses a temporary session. Home Assistant’s
  delivery check is tied to the current TV registration. Neither requires
  a third-party testing service.
- **Playback and alerts.** Frigate API requests and the alternate live
  connection reject redirects. Opah checks the chosen stream before opening,
  retrying, switching or resuming it. The app never creates a server stream
  to make a camera play. Opah rechecks queued alerts against access
  and privacy rules before display. Inline recording previews start muted,
  share the original alert’s one-minute limit and use no persistent video
  cache. A pause or loss of access ends the preview. The alternate live
  connection also buffers video in memory and accepts only streams
  associated with the selected camera.
- **Home Assistant.** Opah accepts size-limited JPEG and PNG previews only
  from supported paths on the saved server, without redirects or disk
  caching. Notices and their action permissions expire within five minutes.
  Replacement, disconnection or a privacy change can invalidate them sooner.
  Buttons submit a notification action event using the original registration.
  They cannot supply arbitrary service calls or external URLs.
- **Updates.** Before handing an in-app update to Android, Opah checks the
  SHA-256 checksum, package name, version and signing identity.

</details>

[Report a security problem privately](https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/security/advisories/new).
**Playback diagnostics** can show camera names and identifiers. Copy only
what you need, such as the video format and resolution. Keep passwords,
server addresses, camera names, images and raw logs out of public issues.

[Back to Opah](../README.md) · [Connection help](installation.md#connect-to-frigate) · [Home Assistant setup](home-assistant.md#connect-your-tv)
