# Consumer ProGuard/R8 rules for :morideobfuscator
# Preserve enum names and valueOf()/values() used across the JS <-> Kotlin JSON boundary.
-keepclassmembers enum moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiFailureKind {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiAudioQuality {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
