# The short-film swarm

An objective becomes a short film made of **still frames**: a concept, a storyboard, one style sheet, one picture per shot from the image model, a review that can send single shots back, an `.mp4` that ffmpeg assembles from them, and your approval. The result is a `Media` artifact of type `video/mp4`.

**This swarm needs the desktop app.** The frames step needs an OpenAI connection and the assemble step runs ffmpeg on your computer. On Android the two steps have no executor, and the engine blocks them as "not available in this runtime" instead of waiting for them. It also **spends money** (one image per shot), so it runs only when you start it: a schedule refuses a swarm with the frames or assemble step (`ScheduleVetting`), and it is not part of the coding suite.

**To start it:** Swarm › Orchestrate lists it by name where the app can run its two film steps (the desktop, where `Main.kt` registers them). Pick it and type the objective (*a film about a lighthouse keeper who finds a letter*). Elsewhere it is not offered.

## The steps

| Step | Who | What it makes |
|---|---|---|
| `concept` | Product Manager | A logline, tone, look and story beats; 6 to 24 shots unless the objective says otherwise. |
| `storyboard` | UX Designer | **One JSON artifact**: the shot list (below). |
| `style-sheet` | UX Designer | One style block that is added to every shot's prompt. |
| `frames` | `film-frames` (providers/llm) | One PNG per shot, drawn from the storyboard and style sheet. |
| `frame-review` | Adversarial Reviewer | A JSON object naming the shots to draw again. |
| `assemble` | `film-assemble` (desktop) | `film.mp4`, a `Media` artifact. |
| `approve-film` | You | The last step, and only a person completes it. |

The roles are built-in ones; nothing here invents a role. The storyboard step is asked for exactly this and nothing else:

~~~
{"shots":[
  {"id":"s01","prompt":"A lighthouse at dusk, wide shot, low sun","durationSeconds":4,"narration":"It stood alone."},
  {"id":"s02","prompt":"A letter on a wooden table, lamplight","durationSeconds":6}
]}
~~~

## Limits

Every limit is a named constant (`workflow/FilmStoryboard.kt`), quoted in the messages, and checked by `FilmStoryboardTest`. What the parser will not accept is an **error** and gives no storyboard; what it can fix it fixes and names in a **warning**.

| Limit | Value | Over it |
|---|---|---|
| `FILM_MAX_SHOTS` | 60 | Refused (a story with its end cut off is not the story). |
| `FILM_MIN_SHOT_SECONDS` .. `FILM_MAX_SHOT_SECONDS` | 1 .. 15 | Clamped, and a warning says so. A missing duration is `FILM_DEFAULT_SHOT_SECONDS` (4). |
| `FILM_MAX_TOTAL_SECONDS` | 300 | Refused. |
| `FILM_MAX_PROMPT_CHARS` | 1500 | Refused; a blank prompt is refused too. |
| `FILM_MAX_NARRATION_CHARS` | 600 | Cut, with a warning. |
| `FILM_MAX_STYLE_CHARS` | 2000 | Cut, with a warning. |
| `FILM_MAX_SHOT_ID_CHARS` | 40, letters, digits, `-` `_` | Refused: ids become file names. A missing id is made up (`s3`). |
| `FILM_MAX_STORYBOARD_CHARS` | 200000 | Not parsed. |
| `FILM_IMAGE_BUDGET_DEFAULT` | 40 images per run | See below. |
| `FILM_FRAME_PARALLELISM` | 3 frames at a time | |
| `FILM_SHOT_MAX_RETRIES` | 2 (so at most 3 tries per shot) | The shot fails, and the step says which. |
| `FILM_FFMPEG_TIMEOUT_MILLIS` | 15 minutes | ffmpeg and everything it started is stopped. |

The parser accepts the JSON bare, in a fenced block (with or without a language tag), or with prose around it; trailing commas and comments are tolerated; `duration` and `duration_seconds` are read as `durationSeconds`; a bare array works. It never throws. All of it is model text and is treated as data: see the [threat model](THREAT_MODEL.md#short-film-desktop).

## The image budget

The frames step counts **every image it asks for, retries included**, per run. If the storyboard needs more new images than the run has left, the step **fails before drawing anything** and says so:

~~~
The storyboard needs 50 new images, but this run's image budget is 40 and 0 are already used.
To raise the budget set the environment variable AIVE_FILM_IMAGE_BUDGET (now 40, at most 500),
restart the app and run this step again, or cut shots from the storyboard. Frames already drawn are kept.
~~~

Set `AIVE_FILM_IMAGE_BUDGET` before starting The Aive (a whole number, kept between 1 and `FILM_IMAGE_BUDGET_CEILING`, 500). The count is kept on this computer (in the frame store, taken before each picture is asked for), so restarting the app does not give it back; a run that is started again from a task is a new workflow run and starts a new count. Reusing frames that were already drawn costs nothing and is not counted.

## Frames are kept, and shots can be sent back

Frames are filed by the **film**, not by the run: `~/.aive/film/frames/film-<16 hex digits>/<shot id>.png`. The folder name is a hash of the style sheet and every shot's id and prompt (`FilmKey`; not the durations, which cost no image). So when the frames step runs again for the same storyboard it finds the pictures it already drew and draws only:

1. shots with no picture (a failed shot, a deleted file),
2. shots the **frame review** sent back, and
3. shots named in the frames step's own objective, if you edited it: a line `regenerate-shots: s03, s07` and **Run again from here** on the frames step's card. (A step's objective is changed on a copy of the hive, **Swarm** → **Orchestrate** → **Edit a copy**, and applies to the runs that copy starts. For a run already started, the frame review is the way to send shots back.) The line stays in the swarm's text, so it is acted on **once per run** (the same set of shots is not drawn again after a restart or a repeated check by the engine); name a different set, or send the shots back from the frame review, to draw them again.

The reviewer states its result as a JSON object (or a line `regenerate-shots: s03, s07`); `FilmFrameReview.parse` reads it and keeps only valid ids:

~~~
{"regenerate-shots":["s03","s07"],"notes":"s03 has a watermark; s07 breaks the style"}
~~~

**The assemble step is the gate.** While the review lists shots, `assemble` does not run: it fails, names the shots, writes them into the film's folder (`regenerate.txt`), and says to run the frames step again. A review that says `VERDICT: reject` or `revise` without naming shots stops it too, with the reason. Run again from the frames step ([Run again from a task](architecture/ARCHITECTURE.md)): only the listed shots are drawn, the rest are kept, and the list is cleared once they are drawn. If a sent-back shot fails again, it stays on the list.

## Assembling

`FfmpegFilmPlan` builds the ffmpeg argument list as a pure function (`FfmpegFilmPlanTest`): a looped still per shot, scaled to cover 1280 x 720 (even dimensions are forced), a gentle zoom of 8 % over the shot, a half-second crossfade into the next shot, H.264 in `yuv420p`, 25 frames a second, no audio. Each clip runs one crossfade longer than its shot, so a crossfade starts when the next shot's time begins and **the film is exactly as long as the shots add up**.

~~~
ffmpeg -nostdin -hide_banner -loglevel error -nostats -progress pipe:1
  -f image2 -pattern_type none -loop 1 -framerate 25 -t 4.500 -i /…/film-…/s01.png
  -f image2 -pattern_type none -loop 1 -framerate 25 -t 6.000 -i /…/film-…/s02.png
  -filter_complex "[0:v]scale=2560:1440:…,zoompan=…[v0];[1:v]…[v1];[v0][v1]xfade=transition=fade:duration=0.500:offset=4.000[vout]"
  -map [vout] -c:v libx264 -preset medium -crf 20 -pix_fmt yuv420p -r 25 -movflags +faststart -an
  -metadata comment=AI-generated still frames assembled by The Aive with ffmpeg -y film.partial.mp4
~~~

It is run through the same argument-list runner as the CLI agents (`CliProcessRunner`), found with `CliLocator`, with an environment of `PATH`, the temp folders and locale only. The output goes to `~/.aive/film/output/<run>/film.mp4` (written as `film.partial.mp4` and renamed when it is whole; deleted on failure or cancel). If ffmpeg is not installed the step fails at once with how to install it. Progress is read from ffmpeg's `-progress` lines.

## Where things are

| Thing | Place |
|---|---|
| Swarm, storyboard parser, limits, review parser | `shared/…/workflow/ShortFilmWorkflow.kt`, `FilmStoryboard.kt`, `FilmFrameStore.kt` |
| Frames step | `providers/llm/…/FilmFramesExecutorIntegration.kt` (uses `OpenAiNodeCharacterImageApi`, the node-character pipeline's client) |
| Assemble step, ffmpeg plan, file store | `desktopApp/…/FilmAssembleExecutorIntegration.kt`, `FfmpegFilmPlan.kt`, `FileFilmFrameStore.kt` |
| Registration | `desktopApp/…/Main.kt`, beside the test runner |
| Tests | `FilmStoryboardTest`, `ShortFilmWorkflowTest`, `FilmFramesExecutorIntegrationTest`, `FfmpegFilmPlanTest`, `FileFilmFrameStoreTest`, `FilmAssembleExecutorIntegrationTest` |

## Checked, and not checked

`FfmpegFilmPlanTest` runs the command with the ffmpeg on the computer that runs the tests, when there is one, and checks codec, pixel format, dimensions, length and the absence of audio with ffprobe. The flags were checked with ffmpeg 6.1.1; `zoompan`, `xfade` and `-pattern_type` have changed between releases.

No test calls the image API. The request uses a landscape size (`1536x1024`) and an opaque background; whether each image model accepts that size is not known. The whole swarm, with real agents writing the storyboard, has not been recorded as run end to end.

## Defaults the owner may overrule

- **Frames are filed by what they are drawn from, not by run.** An identical storyboard and style gives the old pictures back, free. For new ones, change a prompt, name the shots in `regenerate-shots`, or delete the film's folder.
- **Editing one shot's prompt redraws every frame**, because the film's name includes every prompt.
- **The frame review is a text step.** It is given each shot's prompt and the frame's file location, not its pixels, so only a source that opens image files can find a six-fingered hand. Your approval of the film is where eyes land.
- **The gate is the assemble step, not the review step**, because a failed review could not then record which shots to redraw.
- **The budget counts every attempt, per run.** There is no daily or per-film cap, and it is set by an environment variable, not in the app.
- **40 images is lower than the 60 shots allowed.** A film of 41 to 60 shots needs the budget raised first.
- **Frames are 3:2 and cropped to 16:9**, which trims about a sixth of each picture's height (`FILM_FRAME_SIZE`, `FfmpegFilmPlan.DEFAULT_*`).
- **8 % zoom, half-second crossfade, 25 fps, crf 20, 1280 x 720, silent.** Narration is kept in the storyboard and never drawn, spoken or sent to ffmpeg.
- **The two film steps run on this computer only**, not on a pool node, because they read and write local files.
- **Films and frames are not cleaned up.** `~/.aive/film` grows by a few megabytes per frame; delete old folders by hand.
- **OpenAI only.** Another image source implements `FilmImageApi`.
