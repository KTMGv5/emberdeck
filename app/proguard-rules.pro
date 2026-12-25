# Called from C++ by name
-keep class com.emberdeck.emu.core.NativeEmulator { *; }
-keep class com.emberdeck.emu.library.LinkedFiles { *; }
# The code is public anyway, and crash reports stay readable
-dontobfuscate
