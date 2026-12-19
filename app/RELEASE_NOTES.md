# Release notes

Version format: v1.xx.yy, where xx is the pull request number and yy the commit number within it.

## Sidekick v1.01.01 (build 14)
- Renamed Smart Live to **Sidekick**, with a new package: `com.stastyle.sidekick`. It installs as a new app next to the old one; meetings and settings are not carried over.
- Source moved out of Touchless Studio into the public GitHub repo Stastyle/sidekick.
- Recording notification, about screen and key banner say Sidekick; log tag `Sidekick`.
- No other change to behaviour, screens or features.

# Smart Live (Touchless Studio, before the rename)

## v1.01.02
- Fact check: when Google Search grounding is refused for the API key (free-tier keys answer HTTP 429 to requests that use it), the claims are now checked from the model's own knowledge instead of ending as "The fact check did not finish". The card says that the verdicts have no sources, and why.
- After a refusal, search is left alone for 10 minutes so every part of the meeting is not delayed by a request that fails first.
- A fact check that fails for another reason now shows the reason and a "Check again" button that runs only the fact check.
- Failed analysis, fact check and summary requests are written to the log (tag `SmartLive`).

## v1.01.01
- First version of Smart Live.
- Records a meeting with the microphone (keeps going with the screen off) and shows a live transcript through the Gemini Live API (`gemini-3.5-transcribe-live`): interim text while people speak, final text per utterance, automatic reconnect and seamless session rotation before the 10-minute session limit.
- Every part of the conversation (30 s / 1 min / 2 min) is processed with `gemini-3.5-flash-lite`: corrected transcript, insights, action items, decisions and open questions.
- Fact check: checkable claims are verified with Google Search grounding and shown with a verdict, a correction and sources.
- Meeting summary when the meeting ends, saved meetings with audio playback (m4a), share and copy.
- Settings: API key (encrypted with Android Keystore), models, spoken language, transcript style, names and terms, insights language.
- Hebrew and English interface, phone, landscape and unfolded layouts.
