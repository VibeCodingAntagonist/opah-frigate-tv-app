# Contributing to Opah

Did you get stuck with the remote, find a TV that plays a camera differently,
or spot an instruction that no longer matches the screen? A short description
of what you tried can help someone with the same setup.

[Report a bug][bug] · [Suggest a change][idea] · [Contribute code](#development-setup) · [Install Opah](docs/installation.md)

**Security concern?** [Report it privately][security]. Keep passwords,
addresses, private links, tokens, camera names, images, raw logs and
configuration files out of public issues and pull requests.

## Before opening an issue

1. [Search existing issues][issues] for the symptom or TV model. If the same
   problem is open, add what’s different about your setup there.
2. Look under **Settings → About & updates** for the Opah version. If
   possible, check the [latest release][releases]. Include the TV model,
   Android version and the version of the service you used. For Home
   Assistant alone, enter `Not used` in the required Frigate version field.
3. [Report a bug][bug] with the shortest sequence of button presses you
   can repeat. Say what you expected, what happened and how often.
   Check any diagnostic details for private information before sharing.

Here’s a short report using a fictional setup.

> Open Cameras. Press OK on one preview. The still picture loads but live
> video stays on Preparing. Back returns to the grid. The same camera’s
> recordings play, and a second camera plays live. It happened three times.

For a video issue, include the [video format and resolution](docs/compatibility.md#camera-video-formats)
if you know them. For notifications, say whether **Preview a TV pop-up**
worked and whether the problem affects Frigate, Home Assistant or both.

## Suggest a change

[Describe the task][idea] you’d like to do with the remote. Which button
presses get in the way today? What would you expect **OK** or **Back**
to do? Mention workarounds you tried. Include examples with fictional
names and data only.

For a documentation correction, link to the heading, give the Opah version
and quote the label on the TV. A suggested replacement sentence is welcome.

## Development setup

Use **JDK 17**, **Android SDK Platform 36** and **Android SDK Build Tools
36.0.0**. Point your local Android tools at the SDK. From the repository
root, use the included Gradle wrapper.

**macOS or Linux**

```sh
./gradlew --no-daemon testDebugUnitTest lintDebug assembleDebug
```

**Windows PowerShell**

```powershell
.\gradlew.bat --no-daemon testDebugUnitTest lintDebug assembleDebug
```

These tasks run available debug unit tests, check Android lint and build the
debug app. The public checkout doesn’t include the project’s private test
suite. If Gradle reports `NO-SOURCE`, say that in your pull request.
Describe how you verified the behavior, including what you couldn’t test.

## Pull requests

- **Keep the change focused.** Explain the user-visible result and link
  the issue if there is one. Include repeatable verification steps with
  fictional data. For a fix, describe the behavior before and after.
- **Use the remote.** Try the directional buttons, **OK** and **Back**.
  Check where focus lands after opening and closing a dialog. Try a longer
  list and a return from the TV’s Home screen when relevant.
- **Check access.** Respect the signed-in account’s camera permissions and
  the TV’s privacy locks. Check the restricted case as well as the allowed
  case. [How Opah protects a shared TV](docs/security-model.md)
- **Report the results.** Run the checks above. List the device and software
  versions you tried and any checks you skipped. For docs, follow the links
  and make sure the steps work in the version you’re describing.
- **Review the files.** Leave out local SDK settings, generated output,
  APKs, signing material, private test data, device captures and real
  server configuration. Never log credentials or complete server responses.

## Style and architecture

The main TV interface uses native Android Views. The source also includes
a Compose interface. Keep networking in the data layer and use `LivePlayer`
for playback so a change in player policy can be checked separately from
the TV’s decoder.

Keep screen state stable when focus moves, the app goes into the background
or Android recreates the activity. Keep long lists responsive on modest
hardware. Explain the size, licensing and maintenance cost of any new
dependency.

[Third-party notices](THIRD_PARTY_NOTICES.md) · [Back to Opah](README.md) · [Compatibility and troubleshooting](docs/compatibility.md)

[bug]: https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/issues/new?template=bug_report.yml
[idea]: https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/issues/new?template=feature_request.yml
[security]: https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/security/advisories/new
[issues]: https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/issues
[releases]: https://github.com/VibeCodingAntagonist/opah-frigate-tv-app/releases/latest
