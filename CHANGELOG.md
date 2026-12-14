# Changelog

## 1.5

- Choose the Gemini model in Settings › Gemini model: "Automatic" (newest Flash, as before) or any model your key can use, including Google's speech-to-text models (Gemini Transcribe).
- Gemini Transcribe models are supported: the audio is uploaded to Google and comes back with the time of every word, grouped into sentences.
- Keys in Google's newer format (not starting with AIza) are no longer described as wrong in the help text.

## 1.4

- Gemini: 15 minutes of audio per request instead of 3, so a one-hour class takes about 4 requests of the free daily quota instead of 20.

## 1.3

- New online engine: Google Gemini (free key from aistudio.google.com). It is made for language classes: German or English words inside a Persian sentence are written in their own language and spelling instead of in Persian letters. Choose "Gemini" under the transcription method.
- The settings have a Gemini key field with a test button; the app picks a current Gemini Flash model by itself.
- In mixed text, question marks and commas after German or English words are no longer turned into Persian ones.

## 1.2

- Faster offline transcription: the recommended model is now Large v3 Turbo Q8, which runs about 3× faster than the Q5 version on phone processors (measured on ARM: about 8 s instead of 25 s of work per 30 s of audio) and is a little more accurate. If you have the Q5 version, the app suggests the faster one.
- The Small model is now Q8 too (faster).
- A newly downloaded model is used right away.

## 1.1

- New languages: "Persian + German" and "Persian + English", for recordings with two languages, such as a language class taught in Persian. The language of every sentence is detected on its own, and each part is written in its own language and script (German is no longer turned into Persian).
- The transcript starts a new paragraph where the language changes, so Persian and German paragraphs each read in their own direction.
- A file name that a sharing app leaves empty shows as "audio file".

## 1.0

- First version.
- Turns recordings into text: Persian, English, German, or automatic language detection.
- Offline on the phone (Whisper, models from Small to Large v3, downloaded or imported in the app) or online with a free Groq key.
- Share a recording from any app, or pick one or more files; work continues in the background with a progress notification.
- Silences are skipped; Persian letters and punctuation are corrected; repeated and invented lines are removed.
- Transcript in paragraphs with times, audio playback along the text, search, copy, share, TXT/SRT/VTT export and editing.
- Interrupted transcriptions continue where they stopped.
