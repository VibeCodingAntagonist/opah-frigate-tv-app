# Third-party notices

Opah includes open-source libraries for the TV interface, playback,
connections and local storage. You do not need to install them separately.

The table groups the direct runtime dependencies in the [app’s dependency
list](app/build.gradle.kts). Gradle’s dependency report for the same revision
also shows the libraries those projects use.

| Project | Use | License |
| --- | --- | --- |
| AndroidX Core, Activity, Lifecycle, DataStore, ProfileInstaller | Android application foundation | Apache License 2.0 |
| [AndroidX RecyclerView](https://developer.android.com/jetpack/androidx/releases/recyclerview) | Scrolling lists and grids | Apache License 2.0 |
| [AndroidX Room](https://developer.android.com/jetpack/androidx/releases/room) | Local database | Apache License 2.0 |
| Jetpack Compose and Compose for TV | User interface | Apache License 2.0 |
| AndroidX Media3 | RTSP/HLS playback and UI | Apache License 2.0 |
| Kotlin and kotlinx.coroutines/serialization | Language and concurrency/JSON runtime | Apache License 2.0 |
| OkHttp | HTTP transport | Apache License 2.0 |

Test-only dependencies include JUnit 4 (Eclipse Public License 1.0) and
AndroidX test libraries (Apache License 2.0). The Gradle wrapper, Android
Gradle Plugin and other build tools retain their respective licenses.

This notice is informational and does not replace the license text provided by
each project.
