# SPDX-License-Identifier: AGPL-3.0-or-later
# kotlinx.serialization ships its own rules; keep our @Serializable classes' generated serializers.
-keepclassmembers @kotlinx.serialization.Serializable class app.anvilfit.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class app.anvilfit.**$$serializer { *; }
