# Install Opah on Android TV or Google TV

**Opah 0.8.0** · [Get the APK](#download-the-correct-file) · [Watch cameras](#connect-to-frigate) · [Use Home Assistant](home-assistant.md#connect-your-tv) · [Update an existing TV](#update-opah)

On the TV, enter **`3189576`** in **Downloader by AFTVnews**. On a phone
or computer, [download the APK from GitHub][apk]. Choose whichever is easier.

## Before you begin

You'll need **Android TV or Google TV running Android 7.0 or newer**.
The TV needs to reach the service you want to use.

| What do you want on the TV? | Have this ready |
| --- | --- |
| Live cameras, recordings or camera alerts | A working [Frigate](https://frigate.video/) setup, its web address and your login |
| Messages from your home automations | Your [Home Assistant](https://www.home-assistant.io/) address and login |
| Both | Both accounts. You can set up one now and add the other later. |

For a shared TV, ask for a Frigate account restricted to the cameras everyone
can see. A standard **viewer** account can still see *all* cameras.
[Choose who can watch](security-model.md#in-everyday-terms)

## Download the correct file

Both methods use the same APK, an Android installation file from Opah’s
GitHub releases.

### Download directly on the TV

1. On your TV, open Google Play and install [Downloader by AFTVnews](https://play.google.com/store/apps/details?id=com.esaba.downloader).
2. Open Downloader. On its home screen, enter **`3189576`** in the address
   box and choose **Go**.
3. The code points to [Opah’s latest APK on GitHub][apk].
   Wait for the download to finish. If the installer doesn’t open, select
   `opah-latest.apk` in Downloader’s file manager.

### Or transfer the APK from another device

1. [Download opah-latest.apk from GitHub][apk].
2. Copy it to the TV with a USB drive or a file transfer app you trust.
3. Open the file on the TV with a file manager.

If you visit [GitHub Releases][releases] yourself, look under **Assets**.
`opah-v0.8.0.apk` and `opah-latest.apk` in the 0.8.0 release contain
the same app. The `.sha256` file is for [checking the download](#optional-check-the-download).
The source archives can't be installed on the TV.

## Install it on the TV

1. If Android asks, open the settings it offers. Allow **Downloader** or
   the file manager you just used to install apps. Wording varies by TV.
2. Press **Back**. If the installer has closed, open the APK again.
3. Choose **Install**, then **Open**. Look for **Opah** in your TV's apps
   if you already closed the installer.

You can turn off that install permission afterward. If the TV blocks
installation, check [Android's installation rules](#about-androids-installation-rules)
before changing any other settings. Only use files from [Opah's releases][releases].

## Choose your connections

![Choose services offers Frigate, Home Assistant and Both, with focus on Frigate](screenshots/28-guided-setup.png)

On **Choose services**, select **Frigate**, **Home Assistant** or **Both**.
With **Both**, use **First connection** to choose which service to set up
first. Then choose **Continue**.

- **Home Assistant only?** [Connect the TV and send a test message](home-assistant.md#connect-your-tv). You can finish without Frigate.
- **Coming back later?** Open **Settings → Connections**. Choose **Resume setup** for unfinished steps. If both services are already set up, select the one you want to change.
- **Already connected?** Use **Check setup** to test your saved connections without entering the passwords again.

## Connect to Frigate

1. In **Frigate address**, enter the address you use in a browser,
   including the part before the server name and any port number. Prefer
   HTTPS. An address might look like `https://frigate.example:8971`.
2. Select **Username** and **Password** to type with the TV keyboard.
   Leave **Advanced live video options** closed unless your live video
   uses a different host or port.
3. Choose **Sign in and save**. If you used **Check connection** first,
   you still need to save, even when the test says **Connected**.
4. Choose what this TV can receive and show. It's fine to leave alerts off.
   If you changed notification choices, use **Apply choices** when prompted.
   **Protect settings with a PIN** secures Settings. [Lock cameras separately](security-model.md#lock-a-camera-on-this-tv).
5. Finish with **View cameras**. Highlight a preview and press **OK**.
   You should see that camera playing full screen.

<details>
<summary>I opened Frigate from Settings and the buttons look different</summary>

In **Settings → Connections → Frigate**, choose **Connect Frigate** for a
new connection or **Change connection** to edit an existing one. Keep
**Same as Frigate (recommended)** for live video unless your setup needs a
different address. Choose **Test connection** to check your entries,
then **Connect** to save.

</details>

<details>
<summary>My Frigate address already works without a login</summary>

Use this option **only on a trusted private network** where the TV should have
that access. Frigate's internal port `5000` gives unrestricted administrator
access. Never expose it to the internet. Prefer a signed-in account on shared TVs.
[How Frigate account permissions work](https://docs.frigate.video/configuration/authentication/)

If you already use a private address without a login, enter the full address,
including `http://` or `https://` and any custom port. Turn on **Connect without
signing in** if the switch is visible. Port `5000` selects this mode and
hides the switch. In guided setup, choose **Check connection**, then
**Connect and save**.

If you expected a password field and it disappeared, check the address and
return to your usual signed-in connection. If sign-in fails, check the account in Frigate first.

</details>

### Connect through a sign-in proxy

If your Frigate address is protected by a sign-in proxy, enter its `https://`
address and open **Proxy sign-in**. With Authentik, choose **App password** and
enter your Authentik username and app password. If your proxy gives you header
names and values, choose **Custom headers** and enter each pair. Fill in the
Frigate username and password only if Frigate asks for its own sign-in.

Check the connection and save it. Press **OK** on a camera to watch through
the proxy. Your proxy needs to allow Frigate’s live-video WebSocket. This setup
was tested with Authentik Proxy mode and Frigate 0.18.4. [Authentik app passwords](https://docs.goauthentik.io/add-secure-apps/providers/proxy/header_authentication/#receiving-http-basic-authentication) · [Frigate proxy setup](https://docs.frigate.video/guides/reverse_proxy/#websocket-support)

### If you get stuck

| What you see | What to do next |
| --- | --- |
| The TV can't reach Frigate | Open the same address on a device on the TV's network. Check the spelling, port and whether the TV is on a guest network. |
| Sign-in fails | Try that account in Frigate. If the TV reports a certificate problem, have the server owner check the certificate and address. |
| A saved connection needs attention | Open **Settings → Connections → Check setup**. If the check fails, use **Manage Frigate → Change connection**. After saving, return to **Check setup**. |
| A camera is missing | Check what the same account can see in Frigate, then check [privacy and camera locks](security-model.md). |
| You see a still picture but it won't play | The preview and live video use different connections. [Check live playback](compatibility.md#camera-video-formats) before changing the login. |

## Get started with the remote

| From here | Press | What happens |
| --- | --- | --- |
| Camera preview | **OK** | Watch live |
| Camera preview | Hold **OK** | Open options such as **Pin as favorite** or **Refresh preview** |
| Left edge of the grid | **Left** | Open the menu for **Activity**, **Clips** and **Settings** |
| Video with controls hidden | **OK** | Show playback controls. Choose **30 seconds earlier** to replay a recent moment if Frigate recorded it. |
| Standard playback | **Back** | Hide visible controls. Press again with the controls hidden to leave. |

To open a camera straight from the TV’s Home screen, [give it a remote
button or automation shortcut](screenshots.md#open-a-camera-by-link).

[Explore the TV screens](screenshots.md) · [Using another live connection](compatibility.md#another-live-connection)

## Optional TV alerts

1. Open **Settings → Notifications → Frigate alerts** and turn on **TV alerts**.
   Allow Android notifications and pop-ups if prompted. Return to Opah
   and check that **TV alerts** is on.
2. To see a message over another app, open **Settings → Notifications → TV pop-ups**.
   Set **Display time** to a duration and choose **Allow TV pop-ups**.
3. Return to that page and choose **Preview a TV pop-up**. If it's missing,
   check the permission, display time and whether notifications are paused.

The sample checks whether Opah can draw a pop-up. A real camera alert also
needs activity from Frigate. [Choose what appears on screen](screenshots.md#optional-tv-notifications)
or [troubleshoot alerts](compatibility.md#tv-alerts-and-monitor-mode).

## Update Opah

Open **Settings → About & updates** to see the **Installed version**.
A dot on the Settings gear means an update is available.

1. Choose **Check for updates** and read what's new.
2. Choose **Download update**. Wait for Opah to check the file.
3. Choose **Install update** and confirm in Android's installer. Android
   may ask you to allow **Opah** to install apps, even if you previously
   granted that permission to Downloader. After granting permission,
   return to Opah and select **Install update** again.
4. Reopen **About & updates** and check the installed version.

**Check automatically** looks for updates by default. You decide when to
download and install. If verification fails, retry the download in Opah.
For a manual update, [download the APK](#download-the-correct-file)
and open it over the existing installation. Normal updates keep your
connection, camera views and preferences.

**Android says the apps are incompatible?** Stop before uninstalling.
Check that both copies came from [Opah's releases][releases]. Uninstalling
removes local data, including the saved login.

### One-time step when moving from 0.2.0 to 0.2.1

These two early releases used different signing keys. Make sure you have
your server address and login before removing 0.2.0. Install the official
replacement and connect again. Later updates normally install in place.

## Remove Opah

Open your TV's app settings, select **Opah** and choose **Uninstall**.
This removes Opah's local data on that TV. Your Frigate recordings remain
on the server. [What else is saved and how to disconnect](security-model.md#information-kept-on-the-tv)

## Optional: check the download

<details>
<summary>Compare checksums on Windows, macOS or Linux</summary>

Download the versioned APK and its matching `.sha256` file from
[the same release][releases]. The commands below use 0.8.0. Run them in
the folder where you saved the files. Substitute your version if needed.

**Windows PowerShell**

```powershell
Get-FileHash .\opah-v0.8.0.apk -Algorithm SHA256
Get-Content .\opah-v0.8.0.apk.sha256
```

**macOS**

```sh
shasum -a 256 opah-v0.8.0.apk
cat opah-v0.8.0.apk.sha256
```

**Linux**

```sh
sha256sum opah-v0.8.0.apk
cat opah-v0.8.0.apk.sha256
```

Compare the 64 letters and digits, ignoring capitalization. If they differ,
discard the APK and download it again from GitHub.

</details>

## Optional: install with ADB

<details>
<summary>Use an existing Android Debug Bridge connection</summary>

If you already use [Android Debug Bridge](https://developer.android.com/tools/adb) and only the intended TV is
connected, run the following from the folder containing the APK.
Replace the version with the one you downloaded.

```sh
adb install -r opah-v0.8.0.apk
```

The `-r` option keeps app data during a compatible update. Turn off wireless
debugging when you're finished.

</details>

## About Android's installation rules

Android installation options vary by device and region. If Android blocks
the APK, read the message on the TV and check [Google's installation guidance](https://developer.android.com/developer-verification/guides).
Keep the TV's security protections enabled.

[Back to Opah](../README.md) · [Visual guide](screenshots.md) · [Get help](compatibility.md)

[apk]: https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/releases/latest/download/opah-latest.apk
[releases]: https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/releases
