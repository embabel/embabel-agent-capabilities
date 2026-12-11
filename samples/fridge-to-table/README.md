<img src="logo.png" alt="" width="96" height="96">

# Fridge to Table

Take a photo of your fridge, or a few (the shelves, the vegetable drawer), and say or type what you'd like. Fridge to
Table finds the ingredients, plans a recipe, reads it aloud and draws the dish. One
[Embabel](https://github.com/embabel/embabel-agent) agent does it, using every capability in this library.

https://github.com/user-attachments/assets/c7c1fb2f-1162-4e5e-b27c-6051a510d1ba

<p>
  <img src="results.jpg" alt="Fridge to Table on a phone: what's in the fridge, marked in the photo, with Walter's first line and the one thing that isn't food" width="270">
  <img src="results-dish.jpg" alt="The recipe's tips, the drawn dish, and Walter reading the recipe aloud" width="270">
</p>

A real run, recorded on a Galaxy phone against Fornax4j on the agent's GPU; recipe by OpenAI.

## What it does

The agent, [`FridgeToTableAgent`](src/main/kotlin/com/embabel/sample/fridgetotable/FridgeToTableAgent.kt), has one
action per step. Embabel plans their order from what each one takes and makes.

| Step | Capability | Model |
|---|---|---|
| `transcribeRequest`: write down the voice note (skipped when the request is typed, or nothing is asked) | `Transcription` | `whisper-base.en` |
| `findIngredients`: find the foods and drinks in each photo, with a box round each, and what isn't food | `ObjectDetection` | `qwen3-vl-4b` |
| `pickTips`: pick the three cooking notes that fit best | `Reranking` | the readiest reranker (Qwen3-Reranker 0.6B) |
| `planRecipe`: write the recipe | Embabel's chat | a hosted model, or a local one |
| `readAloud`: read the recipe aloud, as Walter by default | `SpeechSynthesis` (and Embabel's chat, for Walter's words) | `kokoro` |
| `drawDish`: draw the finished dish | `ImageGeneration` | `z-image-turbo` |

A frontier model does the thinking, and small local models do the seeing, hearing, drawing and speaking. Each step
names the model that did it, and where it ran: "3 ingredients found by qwen3-vl-4b, on the agent's own GPU" (the machine
the agent runs on, not the phone, whether the model runs in-process or on a Fornax4j server there; a server at any other
address reads "on" that host's name), or for a hosted
chat model, "hosted by" the provider Embabel is configured with. If a model is missing or can't run, only its own
step says so and the rest carry on. Without an image model, for example, the recipe still comes, just with no picture.

The picture is the slowest step, so it comes last: `drawDish` takes the meal (everything else the run made), so
Embabel plans it after the recipe is read aloud. The page shows the meal as soon as it is ready, with a card for the
picture that fills in when the picture comes: until then, a spinner over a drawing of a cook at work. A picture that fails says why in that card, and the meal stands.

One photo rarely shows the whole fridge, so a run takes up to four, added one at a time. Each shows as a thumbnail
with a button that removes it. Each photo is looked at on its own, and the ingredients are then merged: names that
differ only in case, spacing or a plural with `s` or `es` (`egg` and `Eggs`, `tomato` and `tomatoes`) are one
ingredient, named as first found, while `pepper` and `green pepper` stay two. The step says how many photos and
ingredients there were: "5 ingredients found in 3 photos by qwen3-vl-4b, on the agent's own GPU". With the meal, the
marked photos are in a row to swipe through.

**Plan a meal** opens the results page, which shows the steps as they go, then the meal: the cook's first line, the
marked photos, the recipe, the picture and the spoken recipe. Its back button (or the phone's) goes back to a fresh
start, for the next photos. A run still going is left behind: the page stops following it. A run that stopped before
its meal (a photo refused, say) keeps its photos and request at the start, to be fixed and planned again.

The spoken recipe plays by itself as soon as it is ready, with a button to pause it and play it again. A browser lets
a page play sound only after a tap, so the page readies its player on the **Plan a meal** tap. If the browser still
won't let it start, the page says so and shows **Tap to hear the recipe**. Once muted with the player's own controls,
it no longer starts by itself. A phone's silent mode or media volume is the phone's: a page can't see it.

To speak the request, tap **Tap to speak your request**. It listens until a second tap, about 1.5 s of quiet after you
stop speaking, or 30 s, whichever comes first. Ask for nothing, by voice or typed, and the meal is planned from what's
in the fridge alone.

The vision model first lists the foods and drinks it sees in each photo, then boxes only those, so it finds what is in
your fridge rather than looking for a fixed list. A box is left out when it covers nearly the whole photo (the model
couldn't place the food), when it is round the same place as one before it (the model named one thing twice), or when
the model scores it low (`qwen3-vl-4b` gives no score). A photo a phone stored on its side is turned the way up it is
shown as it arrives (`Media.upright()`), so the boxes, the marked photo and the photo the page shows agree. The count
in "3 ingredients found" is of the kinds of food whose boxes are kept, merged across the photos: two carrots are one
ingredient. When the photos were looked at and no food was kept in any of them, the page shows an empty fridge above
them.

A fridge holds more than food. Each photo is also asked, the same way, for the things in it that aren't food
(cleaning products, toiletries, cosmetics, batteries or medicine), and those are kept apart: they get no box, are never
ingredients, and so never reach the recipe, the tips or the picture. The page lists them in one line under the photos
("Not food: toothpaste, dish soap"), and Walter has a word about them. When the model puts one among the foods anyway,
a short list of names in [`NotFood`](src/main/kotlin/com/embabel/sample/fridgetotable/NotFood.kt) (toothpaste, soap,
batteries and the like, as the last words of a name) still keeps it out; the list knows only those names.

The cooking notes are in [`cooking-notes.txt`](src/main/resources/cooking-notes.txt), one per line.

## Where the models run

Every model except the chat model runs on [Fornax4j](https://fornax4j.org), in one of two places:

- **In-process, the default.** The models run inside the sample's JVM, on this machine's GPU (Vulkan on Linux, Metal
  on Apple silicon). Nothing else to install or start: the starter brings Fornax4j's engines and this machine's
  natives. A model not on disk yet is downloaded into the Hugging Face cache on its first use, about 25 GB in all, most
  of it `z-image-turbo` (about 21 GB); the log names each one and its size before it downloads. The reranker isn't
  named, so the tips step uses one already on disk and is skipped without one; to download one, start with
  `--fridge-to-table.models.reranker=ggml-org/Qwen3-Reranker-0.6B-Q8_0-GGUF:qwen3-reranker-0.6b-q8_0.gguf`.
- **On a Fornax4j Server.** Set `--embabel.capabilities.fornax.url` (or `FORNAX_URL`), and `FORNAX_API_KEY` if the
  server has a key, and the models run there:

  ```sh
  fornax server -m qwen3-vl-4b -m whisper-base.en -m kokoro -m z-image-turbo \
      -m ggml-org/Qwen3-Reranker-0.6B-Q8_0-GGUF:qwen3-reranker-0.6b-q8_0.gguf
  ```

  Use one when several apps share a GPU box, or to use models already loaded in Fornax4j Studio.

## Run it

Build the page, then the app. The page needs Node.js 22 or later:

```sh
cd samples/fridge-to-table/web
npm ci && npm run build
cd ../../..
mvn -pl samples/fridge-to-table -am package -DskipTests
```

The chat model is a hosted one by default: Embabel's default OpenAI model. To run with it:

```sh
OPENAI_API_KEY=... java -jar samples/fridge-to-table/target/fridge-to-table-0.1.0-SNAPSHOT.jar        # in-process
OPENAI_API_KEY=... java -jar samples/fridge-to-table/target/fridge-to-table-0.1.0-SNAPSHOT.jar \
    --embabel.capabilities.fornax.url=http://127.0.0.1:54154                                         # on a server
```

The jar's manifest lets Fornax4j load its native libraries (`Enable-Native-Access: ALL-UNNAMED`). Run from another
launcher, give the JVM `--enable-native-access=ALL-UNNAMED`; `mvn spring-boot:run` and the tests already do.

Then open http://localhost:8080. To use another OpenAI model, add `--embabel.models.default-llm=<model>`. To use another
provider, swap `embabel-agent-starter-openai` in the [`pom.xml`](pom.xml) for that provider's Embabel starter.

### Everything on your computer

For the chat model too, run one on a Fornax4j Server (`fornax server -m qwen3-4b`, say) and turn on the `local`
profile. Embabel reaches the chat model as an OpenAI-compatible server, at `CHAT_SERVER`, else `FORNAX_URL`, else
`http://127.0.0.1:54154`. The other models still run in-process, or on the server too when the URL is set:

```sh
SPRING_PROFILES_ACTIVE=local java -jar samples/fridge-to-table/target/fridge-to-table-0.1.0-SNAPSHOT.jar   # the rest in-process
SPRING_PROFILES_ACTIVE=local java -jar samples/fridge-to-table/target/fridge-to-table-0.1.0-SNAPSHOT.jar \
    --embabel.capabilities.fornax.url=http://127.0.0.1:54154                                              # all on the server
```

`CHAT_MODEL` picks another of the server's chat models (the default is `qwen3-4b`).

### The models for each step

Each step's model is set in [`application.yml`](src/main/resources/application.yml) under `fridge-to-table.models`.
In-process, a model set there is downloaded on its first use if it isn't on disk; on a server, the server must have
it. A step with no model set uses the readiest model that can do it (the `CapabilityRegistry` picks it): in-process,
one on disk; otherwise, one on the server.

The dish's picture is drawn by `z-image-turbo`, a distilled model, at `fridge-to-table.dish.size` (512, for 512×512)
with `fridge-to-table.dish.steps` sampling steps (8) and a guidance scale of `fridge-to-table.dish.cfg-scale` (1), as
the model is made for. On one test machine that takes about 32 s once the model is loaded, and about 106 s with its
first load. The steps are most of what a picture costs: fewer are faster and rougher.

`flux2-klein` draws a richer picture, more slowly (about 150 s at 768×768, 12 steps and a guidance scale of 4, its
own, on the same machine). Add it
to the server (`-m flux2-klein`; it shares its text encoder with `z-image-turbo`), or let it download in-process, and
start the sample with:

```sh
java -jar samples/fridge-to-table/target/fridge-to-table-0.1.0-SNAPSHOT.jar --fridge-to-table.models.image=flux2-klein --fridge-to-table.dish.size=768 --fridge-to-table.dish.steps=12 --fridge-to-table.dish.cfg-scale=4
```

### Who reads it aloud

`fridge-to-table.speech.persona` in [`application.yml`](src/main/resources/application.yml) (or `PERSONA`) picks who
reads the recipe aloud. The default, `walter`, is a laid-back, slightly unhinged cook, whipping up whatever is left in
an old fridge: he pauses ("Ohhh, man..."), drifts off, is weirdly proud of the oddest thing in there, and dreams up
wild ideas he then talks himself out of. The recipe he reads stays one a cook can follow: every ingredient with its
amount, every step in order. The chat model rewrites the recipe in his words, from
[`prompts/walter.txt`](src/main/resources/prompts/walter.txt), and the page shows his first line. When the photos
show, all together, fewer than three kinds of ingredient, he says the fridge is a bit bare before he starts; when they
show something that isn't food, he remarks on it, and never suggests cooking with it, tasting it or adding it to
anything, even as a joke; his wild ideas are made only of food from the fridge.

He speaks in `kokoro`'s `am_onyx` voice (`fridge-to-table.speech.walter-voice`), at 0.85 of its pace
(`walter-speed`; 1 is the model's own), and 2.5 semitones lower (`walter-pitch-semitones`; 0 for the voice as it is,
at most 12 either way). The pitch is moved on the agent's own machine, in plain Kotlin, by
[`PitchShift`](src/main/kotlin/com/embabel/sample/fridgetotable/PitchShift.kt): the WAV is resampled, which moves its
pitch and its length together, then stretched back to its length by overlap-add (WSOLA), so his pace stays as set.

A lower voice sounds muffled on a laptop's or a phone's speakers, and the speech model's WAVs are quiet, so his voice
then goes through an EQ ([`SpeechTone`](src/main/kotlin/com/embabel/sample/fridgetotable/SpeechTone.kt), also plain
Kotlin): a high-pass at 140 Hz, 4 dB more at 2.5 kHz and 3 dB more at 5 kHz (`walter-eq`; `false` to leave it out).
Last, it is raised until its loudest sample is 1 dB below full scale (`walter-peak-dbfs`; blank to leave the level as
it is). Together they are what `sox in.wav out.wav highpass 140 equalizer 2500 1q +4 equalizer 5000 1q +3 gain -n -1`
does.

With `plain`, the recipe is read as written, in the speech model's default voice, at its own pace, pitch and level,
with no EQ. Either way, the recipe on the page is the same.

Either way too, what is spoken is first made ready for speech
([`SpokenText`](src/main/kotlin/com/embabel/sample/fridgetotable/SpokenText.kt)), since the speech model reads `1/2`
as "one, two" and `tbsp` letter by letter: fractions are said as words ("half a cup", "one and a half", "three
quarters", and `5/8` as "five over eight"), `½` and the like too; `tbsp`, `tsp`, `g`, `kg`, `ml`, `l`, `°C`, `°F`,
`min` and `hr` after a number are said in full; and `3-4` is "3 to 4". The page, and Walter's words in the meal
(`audio.script`), keep them as written.

## The API

The page uses an HTTP API, which any other client can use too:

- `POST /api/runs` starts a run. It takes multipart form data: a `photo` (PNG, JPEG, GIF or BMP), repeated for up to
  four photos, and either a `voice` note (a WAV) or a typed `request`. It answers `{"id": "..."}` at once, or 400 for
  more than four photos.
- `GET /api/runs/{id}/events` streams the run as server-sent events. Each `step` event gives a step's state (`waiting`,
  `running`, `done`, `unavailable` or `skipped`), its model and, once done, what it did. A `meal` event carries
  everything the run made but the dish's picture, as soon as it is ready: with it the photos' ids (`photoIds`), and for
  each photo the ingredients found in it, with their boxes, and its marked copy (`ingredients.photos`), what isn't food
  (`ingredients.notFood`), and, when Walter reads, all he says (`audio.script`). A `picture`
  event (its `id` and `note`) follows once the dish is drawn, or a `pictureFailed` event (a `message`) if it couldn't
  be; either ends the stream, and the meal stands. A `failed` event says why a run stopped before its meal.
- `GET /api/media/{id}` serves a photo, a marked photo, a picture or a recording the run saved.
- `GET /api/hello` says which app this is and its version: `{"app": "fridge-to-table", "version": "0.1.0-SNAPSHOT"}`. The
  Android app calls it to test a server address.

Besides the page's own origin, the API admits only Capacitor's (`https://localhost`, and `capacitor://localhost` on
iOS), where the Android app's page runs.

## On your phone

Phone browsers allow the camera and microphone only on HTTPS pages. The simplest way is
[Tailscale](https://tailscale.com):

1. Install Tailscale on the computer that runs the sample, and on your phone.
2. On the computer, run `tailscale serve --bg 8080`.
3. On the phone, open `https://<machine>.<tailnet>.ts.net`.

Without Tailscale, put an HTTPS proxy in front of the sample, such as [Caddy](https://caddyserver.com), with
`caddy reverse-proxy --from <computer's name or address> --to localhost:8080`. Then install Caddy's local certificate
authority on the phone so that it trusts the page.

The sample listens only on the computer it runs on (`127.0.0.1`) and has no login. Expose it only to your own devices.

## On a phone: the Android app

[`fridge-to-table-android`](../fridge-to-table-android) wraps the same page in an Android app, with the phone's own
camera. It asks for the sample's address at first launch, an HTTPS one from `tailscale serve` as above. Its README has
the build steps.

## Tests

```sh
mvn -pl samples/fridge-to-table -am verify          # each action, and the API, against a stub Fornax4j Server
cd samples/fridge-to-table/web && npm test          # the step list, the photos, the boxes, following a run, the
                                                    # results page and going back, the reading that plays by itself,
                                                    # the start's picture, the cook under the spinner, the empty fridge,
                                                    # the WAV encoding and the Android app's paths: server address and its test, camera
```

Once the page is built and its packages are installed, `mvn verify` also runs the page in a headless Chrome or Chromium
(the one installed; `CHROME_PATH` picks another), at a phone's size, against the stub server.

The live tests run with real models, in-process or on a Fornax4j Server. The whole flow, with the photo and voice note
below, needs every model, and the chat model on a server (`local` profile):

```sh
# on a server that has every model, the chat model too
fornax server -m qwen3-vl-4b -m whisper-base.en -m kokoro -m z-image-turbo -m qwen3-4b \
    -m ggml-org/Qwen3-Reranker-0.6B-Q8_0-GGUF:qwen3-reranker-0.6b-q8_0.gguf
FORNAX_URL=http://127.0.0.1:54154 mvn -Pintegration-tests verify -pl samples/fridge-to-table

# in-process, on this machine's GPU, with only the chat model on a server
fornax server -m qwen3-4b
FORNAX_IN_PROCESS=true CHAT_SERVER=http://127.0.0.1:54154 mvn -Pintegration-tests verify -pl samples/fridge-to-table
```

In-process, the tests load the models into their own JVM: run them alone on the GPU.

Another live test, `FindIngredientsIT`, needs only `qwen3-vl-4b`. It finds the ingredients in the photos below, three
times each: the foods in each are found, and no egg or cheese in the one that has none. It also checks that
`fridge-turned.jpg` has its boxes in the same places as `fridge.jpg`, and that the toothpaste and dish soap in
`fridge-not-food.jpg` are found as not food, and never as ingredients.

```sh
FORNAX_URL=http://127.0.0.1:54154 mvn -Pintegration-tests verify -pl samples/fridge-to-table -Dtest=FindIngredientsIT
FORNAX_IN_PROCESS=true mvn -Pintegration-tests verify -pl samples/fridge-to-table -Dtest=FindIngredientsIT
```

## Credits

- The screenshots and the demo video above are of a real run, recorded on a Galaxy phone against Fornax4j on the agent's
  GPU, with the recipe written by OpenAI.
- The fridge photo, [`fridge.jpg`](src/test/resources/fridge.jpg), was made for this sample with FLUX.2 [klein] 4B
  (`flux2-klein`) on Fornax4j.
- [`fridge-turned.jpg`](src/test/resources/fridge-turned.jpg) is `fridge.jpg` stored on its side, with the EXIF tag
  that turns it upright, as a phone stores a photo.
- The photo of a fridge with toothpaste and dish soap among the food,
  [`fridge-not-food.jpg`](src/test/resources/fridge-not-food.jpg), was made for this sample with Z-Image-Turbo
  (`z-image-turbo`) on Fornax4j.
- The photo of a home fridge with no eggs or cheese, [`fridge-at-home.jpg`](src/test/resources/fridge-at-home.jpg), was
  made for this sample with FLUX.2 [klein] 4B (`flux2-klein`) on Fornax4j.
- The voice note, [`request.wav`](src/test/resources/request.wav) ("Something quick and vegetarian for two, please.
  Nothing too spicy."), was spoken for this sample by Kokoro 82M (`kokoro`, voice `af_heart`) on Fornax4j.
- The cooking notes were written for this sample.
- The page's background picture, [`kitchen.webp`](web/src/kitchen.webp), was made for this sample with FLUX.2 [klein]
  4B (`flux2-klein`) on Fornax4j.
- The app's icon (a fork and a leaf on terracotta), used for the [logo](logo.png) above, the Android app's launcher
  icon and its splash screen, was made for this sample with Z-Image Turbo (`z-image-turbo`) on Fornax4j, as were the
  start's kitchen picture, [`start-header.webp`](web/src/start-header.webp), the cook drawing shown while the dish's
  picture is drawn, [`drawing-dish.webp`](web/src/drawing-dish.webp), and the empty fridge shown when no food is found,
  [`fridge-empty.webp`](web/src/fridge-empty.webp).
- The page follows Ionic's own React starter ([ionic-team/starters](https://github.com/ionic-team/starters),
  `react-vite`, MIT licence) for its use of Ionic: Ionic's palette and dark palette, a plain toolbar with a large title
  on iOS, and Ionic's lists, cards and round buttons. The warm off-white page, the terracotta primary colour, the warm
  cards with soft shadows and the larger type were written for this sample.
