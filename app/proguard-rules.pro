# JavaMail relies on reflection; keep its classes if minification is enabled later.
-dontwarn javax.activation.**
-dontwarn javax.mail.**
-keep class javax.mail.** { *; }
-keep class com.sun.mail.** { *; }
-keep class ru.mailmind.app.mail.** { *; }
