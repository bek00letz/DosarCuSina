# What the release build's shrinking must keep, beyond the rules each library ships with its own
# (Room keeps the database it generates, kotlinx.serialization and coroutines theirs).

# The persistence log names a failure by the kind of error, its class's name (PersistenceLog.kindOf),
# never its message: those names must stay readable in a release build.
-keepnames class * extends java.lang.Throwable

# ONNX Runtime, the text reader's engine, ships no rules of its own, and its native library finds its
# Java classes by name and makes some through constructors no Java code calls (a result's tensor and
# its shape): shrinking would take them out or rename them, and every photo would read as nothing.
-keep class ai.onnxruntime.** { *; }

# The catalogs, the words and the travel rules are read from the modules' resources by their full
# path (/com/ar/dosarcusina/...), which shrinking leaves as they are; nothing here depends on a class
# keeping its name or package.

# pdfbox-android references optional JPEG2000 (JP2Decoder, JP2Encoder) and excluded BouncyCastle CMS/cert
# public-key encryption classes that Dosar does not bundle or call: reading a PDF's text and geometry, and
# writing a shared PDF again without its details, keep its pictures' streams as they are.
-dontwarn com.gemalto.jp2.JP2Decoder
-dontwarn com.gemalto.jp2.JP2Encoder
-dontwarn org.bouncycastle.cert.X509CertificateHolder
-dontwarn org.bouncycastle.cms.CMSEnvelopedData
-dontwarn org.bouncycastle.cms.CMSException
-dontwarn org.bouncycastle.cms.KeyTransRecipientId
-dontwarn org.bouncycastle.cms.Recipient
-dontwarn org.bouncycastle.cms.RecipientId
-dontwarn org.bouncycastle.cms.RecipientInformation
-dontwarn org.bouncycastle.cms.RecipientInformationStore
-dontwarn org.bouncycastle.cms.jcajce.JceKeyTransEnvelopedRecipient
