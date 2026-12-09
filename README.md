# N TV Design

ফোন থেকেই Android TV / Google TV পরিষ্কার করার অ্যাপ। কোনো কম্পিউটার লাগে না।

A phone app that cleans up Android TV and Google TV over Wi-Fi and puts the CleanYourTV home screen on it.

## কী কী করা যায়

- **বিজ্ঞাপন ও বাড়তি অ্যাপ বন্ধ:** আগে ব্যাকআপ, তারপর যে অ্যাপ চাও বন্ধ করো। কিছুই আনইনস্টল হয় না, **Restore everything** দিয়ে এক চাপে সব ফেরত।
- **Glass হোম স্ক্রিন (নতুন, ডিফল্ট):** iPhone-এর মতো ফ্রস্টেড গ্লাস, **Recent apps** (খোলা, বন্ধ করা, Clear all) আর ওপরে **RAM কত খালি**। [glass-tv-launcher](https://github.com/schavan78/glass-tv-launcher) থেকে, N TV Design-এর বদল সহ।
- **CleanYourTV লঞ্চার:** Apple TV-র মতো হোম স্ক্রিন, **যেকোনো টিভিতে**। টিভির নিজের হোম অচেনা হলে সেটা বন্ধ করা হয় না, শুধু নতুনটা Home করা হয়। Home ঠিকমতো না বসলে আগের অবস্থায় ফিরে যায়।
- **থিম ও ওয়ালপেপার:** লঞ্চারের লুক বদলাও, নিজের ছবি দিয়েও।
- **ফোন রিমোট** আর **ফাইল পাঠানো:** কোনো APK পাঠালে সেটা টিভিতে নিজে থেকেই ইনস্টল হয়ে যায়।

## ডাউনলোড

[Releases](https://github.com/Pri9has/N-TV-Design/releases/latest) থেকে `N-TV-Design-x.y.z.apk` নামিয়ে ফোনে ইনস্টল করো। Android 8 বা নতুন ফোন লাগবে।

## ব্যবহার

1. টিভিতে: Settings → Device Preferences → About (Google TV-তে Settings → System → About) → **Build**-এ ৭ বার OK। তারপর Developer options → **USB debugging** চালু, **Network debugging** থাকলে সেটাও।
2. ফোন আর টিভি একই Wi-Fi-তে রাখো, অ্যাপ খুলে টিভি বেছে নাও, টিভিতে **Allow** চাপো।
3. **Tidy up** দিয়ে অ্যাপ বন্ধ করো, শেষে **CleanYourTV** হোম স্ক্রিন বেছে নাও। অথবা My TV থেকে সরাসরি **Home screen**।

## Build

Every push to `main` builds the APK with GitHub Actions (`.github/workflows/build.yml`): it builds the newest
CleanYourTV launcher from `upstream/cleanyourtv`, signs it and the app with the key in the `NTV_KEYSTORE_B64` and
`NTV_KEY_PASSWORD` Actions secrets, and attaches the APK to the release for the current `versionName`.
Without the secrets it makes a test build with a throwaway key and publishes nothing.

## Credits

N TV Design is built on [TidyTV](https://github.com/jolan94/tidytv) (MIT), with the TV lists and home screen from
[CleanYourTV](https://github.com/Gathin23/cleanyourtv) (MIT) and [tv-detox](https://github.com/Ansub/tv-detox) (MIT).
It is an independent project, not affiliated with or endorsed by them. See [NOTICE](NOTICE).
