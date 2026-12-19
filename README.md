# Sidekick

**עברית** · [English](#english)

Sidekick (לשעבר Smart Live) היא אפליקציית אנדרואיד לפגישות: מקליטה עם המיקרופון, מציגה תמלול חי דרך Gemini Live API, ומנתחת כל קטע של השיחה לתובנות: נקודות מפתח, פריטי פעולה, החלטות, שאלות פתוחות ובדיקת עובדות (עם Google Search grounding כשהמפתח מאפשר). בסוף הפגישה מתקבל סיכום.

- עובדת עם מפתח Gemini API **של המשתמש** (מ-Google AI Studio), שנשמר מוצפן ב-Android Keystore. אין מפתח בקוד.
- הפגישות נשמרות בטלפון בלבד (JSON + שמע m4a).
- ממשק בעברית ובאנגלית, טלפון, לרוחב ומסך פתוח (מתקפל).

| | |
|---|---|
| חבילה | `com.stastyle.sidekick` |
| גרסה | ראו [`app/RELEASE_NOTES.md`](app/RELEASE_NOTES.md) |
| minSdk / targetSdk | 26 / 35 |
| שפה / UI | Java 8, Android framework Views, בלי ספריות חיצוניות |

### בנייה
- **בטלפון:** Touchless Studio (`github_clone` של הריפו הזה), Build.
- **במחשב:** Android Studio, או `gradle :app:assembleDebug` (להריץ `gradle wrapper` פעם אחת כדי ליצור את `gradlew`).

APK שנבנה במחשב חתום במפתח אחר מזה של הטלפון: יש להסיר את הגרסה המותקנת לפני התקנה.

פרטים טכניים: [HANDOFF.md](HANDOFF.md). `studio.json` הוא תיאור הפרויקט של Touchless Studio.

---

## English

Sidekick (formerly Smart Live) is an Android meeting app: it records with the microphone, shows a live transcript through the Gemini Live API, and turns every part of the conversation into insights: key points, action items, decisions, open questions and a fact check (with Google Search grounding when the key allows it). A summary comes at the end.

- Uses the **user's own** Gemini API key (from Google AI Studio), stored encrypted with Android Keystore. No key in the source.
- Meetings stay on the phone (JSON + m4a audio).
- Hebrew and English UI; phone, landscape and unfolded (foldable) layouts.

**Build:** on the phone with Touchless Studio, or on a computer with Android Studio / `gradle :app:assembleDebug` (run `gradle wrapper` once for `gradlew`). A computer build is signed with a different key than the phone's, so uninstall the installed copy first.

See [HANDOFF.md](HANDOFF.md) for the architecture and [app/RELEASE_NOTES.md](app/RELEASE_NOTES.md) for versions.
