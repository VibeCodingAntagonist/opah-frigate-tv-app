# The Android WebRTC AAR loads its Java entry points and callbacks by name from JNI.
-keep class org.webrtc.** { *; }

# Missing RTSP setup checks use these pinned parser frames as allowlisted evidence.
# Keep their names and bodies so optimization cannot erase or rename that evidence.
-keep class androidx.media3.exoplayer.rtsp.RtspMediaTrack {
    *** generatePayloadFormat(...);
    *** processH265FmtpAttribute(...);
}
