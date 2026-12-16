# DM Translator

A personal Android app (sideloaded, not on the Play Store) that helps with Instagram DMs in
Gulf/Saudi Arabic, Chinese (Mandarin and Cantonese), Korean and Japanese:

- **Friends' messages → English.** A small card in an Instagram chat shows each Arabic (Gulf),
  Chinese (Mandarin or Cantonese), Korean or Japanese message (grey bubble) with its English (blue
  bubble), how to pronounce it, tone, an amber "unclear" tag when the meaning is unsure, and slang
  notes on tap.
- **Comments, captions and Notes → English.** Elsewhere in Instagram a small 文 bubble appears
  when foreign text is on screen, with a count. Nothing is sent until you tap it; then the card
  shows what was on screen. Read only: no Translate or Suggest outside chats.
- **Your reply → Gulf Arabic / Mandarin / Cantonese / Korean / Japanese.** Type in English, tap **Translate** on
  the card, check "This says: …", tap **Use it**. Your draft is replaced; **you** press Send.
- **Reply ideas.** Tap **Suggest** for 3 short replies in their language, each with its English
  meaning. **Use** puts one into an empty message box; **you** press Send.

- **TikTok chats too.** The same card works in TikTok DMs: friends' messages → English, and
  **Translate** for your reply (**Use it** fills TikTok's message box; you press Send). No reply
  ideas, comments or captions in TikTok.

Translations come from Google Gemini (default), Groq, Mistral or OpenRouter, using your own API
keys. Mistral and OpenRouter start with no model: in **Translators**, open one, save the key, tap
**Check connection**, then tap a suggested model (Mistral lists Saba, built for Arabic, first).
OpenRouter's page then lists **All models** your account can use (filtered by your OpenRouter privacy
settings and provider preferences) under **Free** and **Paid** (cheapest first, with the price
in and out per million tokens, and a "thinks" tag where a thinking setting works). Search, then tap one to
save it and check it with one sample message. Paid models use the credit you bought on openrouter.ai;
**Fastest server** adds `:nitro` so OpenRouter picks the quickest host. OpenRouter's **Thinking** setting
(Auto, Off, Minimal, Low, Medium) is sent as `reasoning.effort`; Auto sends nothing and lets the model decide.
If your primary fails (too many requests, rejected key, timeout, server error), every other provider
with a key and a model is tried in turn, in that order, until one answers. A translator that sends
nothing back for 10 seconds is given up on. One that fails in a way only you can fix (key rejected,
model not available, out of credit) is skipped for 2 minutes with the same setup, so it doesn't slow
every message; changing its model or key, **Try again** or **↻** asks it again at once. When a chat has
several untranslated messages, the newest is translated alone first so it shows sooner, then the rest
together. **Fastest wins** (Options → Speed, on by default) asks your top two translators that aren't
resting or skipped at the same time and uses the first answer that passes the checks; the slower one is
stopped. It can use up to twice the requests. The card's bottom line shows who answered and how long it
took (e.g. `OpenRouter · 2.1 s`, plus `1 failed` if one failed first); tap the message to see each
translator's result and time. A provider that answers
"too many requests" (429) sits out for the time it asks for, or 2 minutes, and is skipped meanwhile.
**Home** shows a rate-limit bar for each translator: the fill is what's left, an amber tick marks 20%,
**Almost** means under 20% left, and a striped red bar means **Resting** after "too many requests": Groq reports requests left today and tokens left this minute,
OpenRouter reports free requests left today on a free model (checked when the app opens and on Check connection,
sending only the key; a paid model shows **Paid**, since it has no daily limit), and Gemini only says so once it's limited. The same dots are in the floating
card's ⋯ menu. Free tiers have daily limits and may use what you send to improve their models.
When every translator fails, the card lists each one's own reason (for example "OpenRouter: model not
available with these settings · Gemini: too many requests, resting").

## Privacy

- Message text is sent only to the provider you configured (and to the other provider if you saved
  their keys, as fallbacks). Free API tiers may use submitted text to improve their products.
- To get the meaning right (for example "he" vs "it"), each request also carries the 4 lines just
  before the message on screen as background, including your own messages. They are not translated
  or stored.
- Nothing is written to disk except your settings and your API keys, which are encrypted with the
  Android Keystore. Translations are kept in memory only, and one not seen on screen for an hour
  is forgotten (it's redone with fresh context if it comes back).
- The accessibility service reads text in Instagram and TikTok only. Its only action is replacing the
  text in the chat's message box when you tap **Use it**. It never sends, taps or takes screenshots.

---

## Install and update with Obtainium

1. Install [Obtainium](https://github.com/ImranR98/Obtainium) on the phone.
2. Obtainium → **Add app** → paste `https://github.com/jvytrbl/dm-translator` → **Add**.
3. Tap **Install**. Later, when a new release appears, tap **Update**.

> **Switching from a test build:** test builds were signed with a different key, so Android
> refuses to update them. Uninstall the old DM Translator once, then install from Obtainium.
> You'll need to redo the phone setup below once.

### If Play Protect blocks the install

Play Protect can block sideloaded apps that use an accessibility service ("App blocked").
Play Store → profile picture → **Play Protect** → ⚙ → turn off **Scan apps with Play Protect**,
install or update, then **turn it back on**.

## Phone setup (once)

1. Open DM Translator → **Translators** → tap a translator (Gemini or Groq) → paste its key →
   **Save key** → **Check connection**. Add more translators as fallbacks the same way.
2. **Allow restricted settings** (Android 13+): Settings → Apps → DM Translator → **⋮** (top right)
   → **Allow restricted settings**. (The ⋮ appears after you've tried to turn on the service once.)
3. **Turn on the service:** Settings → Accessibility → DM Translator → on.

The app's Setup section shows a ✓ for each step.

## Using it

| On the card | What it does |
|---|---|
| Swipe the bubbles left / right | Newer / older message among those on screen (up to 10); dots show where you are. A new message jumps back to the newest. Opening another chat starts the card empty |
| Tap the bubbles | Slang notes for this message (fetched on tap in quick mode) |
| `unclear · or "…"` | The meaning is unclear; this is the other possible reading |
| Translate | Translate the reply you typed in Instagram's message box; tap a language to switch |
| Suggest | 3 reply ideas for the message on the card (one extra request) |
| ⋯ | Pause, Hide (shrink to a 文 bubble; tap it to bring the card back), Clear memory (forget stored translations; what's on screen is redone), Reset spot, Settings |
| Grey line at the top | Drag the card anywhere; it remembers the spot. The 文 bubble can be dragged too |

Outside a chat (comments, captions, Notes) the 文 bubble shows how many foreign lines are on screen
(it hides when there are none). Tap it to translate them; after you scroll, **+N new** translates
the lines that came into view. Inbox message previews are skipped (you'll see them in the chat), and
Arabizi detection is off there so ordinary English captions aren't counted.

The main page starts with a **Usage** card: today's requests and tokens per provider (sent,
answers, thinking), the last 7 days, and the **daily budget** (50k / 100k / 200k / 500k / off;
200k by default). The card warns at 80%; at 100% translating pauses until midnight, with a
"Keep going today" button. These are counts only, taken from what each provider reports; no
message text is stored.

The app has four tabs (always dark): **Home** (status and rate limits), **Translators** (main translator,
the fallback line, and per translator: key, model, thinking level), **Options** (pronunciation, Arabizi
detection, "Double-check my reply" (back-translation), second opinion, quick mode, Setup, Privacy) and
**Usage** (tokens today and this week, daily budget). The floating card keeps its own look.

The **→ Gulf Arabic / → Mandarin** entries also appear in the text-selection menu of apps that allow it
(e.g. Chrome). Instagram's own menu doesn't show them, which is why the bar has a Translate button.

---

## One-time release setup (Windows)

Every release must be signed with **the same key**, or Android won't install updates. You create
the key once on your laptop; it never goes into the repository.

### 1. Get `keytool`

`keytool` comes with Java. If `keytool -help` doesn't work in PowerShell, either:

- use Android Studio's copy: `& "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe"`
  in place of `keytool` below, or
- install a JDK: `winget install EclipseAdoptium.Temurin.17.JDK`, then open a new PowerShell window.

### 2. Create the keystore

```powershell
keytool -genkeypair -v -keystore "$HOME\dm-translator-release.jks" -storetype PKCS12 -alias dmtranslator -keyalg RSA -keysize 4096 -validity 36500
```

It asks for a password (choose a strong one and write it down) and some name fields (anything is
fine; your name or just "DM Translator"). With PKCS12 the key password is the same as the store
password.

**Back up `dm-translator-release.jks` and the password** somewhere safe (e.g. a password manager).
If you lose them, you can't publish updates that install over the existing app.

### 3. Copy the keystore as base64

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$HOME\dm-translator-release.jks")) | Set-Clipboard
```

This puts a long line of text on your clipboard.

### 4. Add four GitHub secrets

GitHub → the repository → **Settings** → **Secrets and variables** → **Actions** →
**New repository secret**, four times:

| Name | Value |
|---|---|
| `KEYSTORE_BASE64` | paste the clipboard from step 3 |
| `KEYSTORE_PASSWORD` | the password from step 2 |
| `KEY_ALIAS` | `dmtranslator` |
| `KEY_PASSWORD` | the same password as `KEYSTORE_PASSWORD` |

Never paste these anywhere else (not in chats, issues or commits).

## Publishing a release

Easiest (works from a phone too): on GitHub open **Actions → Release → Run workflow**, type the
new version (e.g. `0.4.1`) and press **Run workflow**. It creates the tag `v0.4.1` itself.

Or push a tag that looks like `v1.2.3` from a computer:

```powershell
git tag v0.4.1
git push origin v0.4.1
```

The **Release** workflow runs the unit tests, builds a signed APK named
`dm-translator-<version>.apk` and publishes it as a GitHub Release. Obtainium picks it up.

- `versionName` comes from the version/tag; `versionCode` = major × 1,000,000 + minor × 1,000 + patch, so
  each new tag must be higher than the last.
- The golden-set evaluation is never run in GitHub Actions.

---

## Troubleshooting

| Problem | What to try |
|---|---|
| Workflow fails at "Decode keystore" | A secret is missing or misnamed; check the four names exactly |
| Workflow fails at "Build signed release APK" | Wrong password or alias; `KEY_ALIAS` must match the `-alias` you used |
| Obtainium: "no releases found" | No tag has been pushed yet, or the workflow failed (repository → **Actions**) |
| "App not installed" / package conflict | An old build signed with another key is installed; uninstall it once |
| The bar doesn't appear | Check the service is still on (updates can switch it off); in chats the card is always on; elsewhere the 文 bubble shows only when Arabic, Chinese, Korean or Japanese text is on screen |
| Messages stop being detected after an Instagram update | Instagram changed its screen layout; open an issue with a screenshot |
| "Too many requests, resting" / 429 | Failed messages retry by themselves (the card shows a countdown); tap **Try again** or the **↻** refresh icon to retry now (it waits while every translator is resting and shows when they're back). Check the rate limits on **Home**; add another provider's key as fallback; keep quick mode on; turn pronunciation off |
| "Model not available with these settings" (OpenRouter) | No host for that model accepts the app's answer format or the Thinking setting: set **Thinking** to Auto, or pick another model from **All models** |
| "Out of credit" (402, OpenRouter) | Your OpenRouter balance is used up: top up at openrouter.ai, or tap a model under **Free** |
| "The API key was rejected" | Re-enter the key in **Translators** and tap **Check connection** |
| Translations are slow | The time per message shows on the bar; try Groq as primary provider |

## Development

- Modules: `:core` (pure Kotlin: sanitizing, prompts, providers, validation, feed logic; all unit
  tests) and `:app` (Android UI, accessibility service, overlay).
- `.\gradlew :core:test` runs the tests; `.\gradlew assembleDebug` builds a debug APK.

## Credits

Interface fonts: Inter and Inter Display (SIL Open Font License 1.1, see `third_party/inter/LICENSE.txt`) and JetBrains Mono (SIL Open Font License 1.1, see `third_party/jetbrains-mono/OFL.txt`), trimmed to Latin characters; Arabic and other scripts use the phone's own fonts.
