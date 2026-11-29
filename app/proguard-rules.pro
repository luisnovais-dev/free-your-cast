# Regras de keep para o APK de release.
#
# O minify está desativado hoje para manter o binário auditável (ver app/build.gradle.kts).
# Quando for ativado, descomente o bloco abaixo.

#-keepattributes SourceFile,LineNumberTable
#-renamesourcefileattribute SourceFile
#
## Ponto de entrada e componentes declarados no manifest.
#-keep class dev.freeyourcast.MainActivity { *; }
#-keep class dev.freeyourcast.boot.BootReceiver { *; }
#-keep class dev.freeyourcast.receiver.ReceiverService { *; }
#
## Reflexão do framework usada por BroadcastReceivers/Services.
#-keepclassmembers class * extends android.content.BroadcastReceiver { public void onReceive(...); }
#-keepclassmembers class * extends android.app.Service { public android.os.IBinder onBind(...); }
