# Fridge to Table

Take a photo of your fridge and say or type what you'd like. Fridge to Table finds the ingredients, plans a recipe,
draws the dish and reads the recipe aloud. One [Embabel](https://github.com/embabel/embabel-agent) agent does it, using
every capability in this library.

![Fridge to Table on a phone: the steps, each naming its model, then the marked photo and the recipe](screenshot.jpg)

## What it does

The agent, [`FridgeToTableAgent`](src/main/kotlin/com/embabel/sample/fridgetotable/FridgeToTableAgent.kt), has one
action per step. Embabel plans their order from what each one takes and makes.

| Step | Capability | Model |
|---|---|---|
| `transcribeRequest`: write down the voice note (skipped when the request is typed, or nothing is asked) | `Transcription` | `whisper-base.en` |
| `findIngredients`: find the foods and drinks in the photo, with a box round each | `ObjectDetection` | `qwen3-vl-4b` |
| `pickTips`: pick the three cooking notes that fit best | `Reranking` | the server's reranker |
| `planRecipe`: write the recipe | Embabel's chat | a hosted model, or a local one |
| `drawDish`: draw the finished dish | `ImageGeneration` | `flux2-klein` |
| `readAloud`: read the recipe aloud, as Walter by default | `SpeechSynthesis` (and Embabel's chat, for Walter's words) | `kokoro` |

A frontier model does the thinking, and small local models do the seeing, hearing, drawing and speaking. Each step
names the model that did it, and where it ran: "3 ingredients found by qwen3-vl-4b, on the agent's own GPU" (the machine
the agent runs on, not the phone; a Fornax4j server at any other address reads "on" that host's name), or for a hosted
chat model, "hosted by" the provider Embabel is configured with. If a model is missing or can't run, only its own
step says so and the rest carry on. Without an image model, for example, the recipe still comes, just with no picture.

To speak the request, tap **Tap to speak your request**. It listens until a second tap, about 1.5 s of quiet after you
stop speaking, or 30 s, whichever comes first. Ask for nothing, by voice or typed, and the meal is planned from what's
in the fridge alone.

The vision model first lists the foods and drinks it sees in the photo, then boxes only those, so it finds what is in
your fridge rather than looking for a fixed list. A box is left out when it covers nearly the whole photo (the model
couldn't place the food), when it is round the same place as one before it (the model named one thing twice), or when
the model scores it low (`qwen3-vl-4b` gives no score). A photo a phone stored on its side is turned the way up it is
shown as it arrives (`Media.upright()`), so the boxes, the marked photo and the photo the page shows agree. The count in "3 ingredients found" is of the kinds of food
whose boxes are kept: two carrots are one ingredient.

The cooking notes are in [`cooking-notes.txt`](src/main/resources/cooking-notes.txt), one per line.

## Start the models

Every model except the chat model runs on a [Fornax4j](https://fornax4j.org) server:

```sh
fornax server -m qwen3-vl-4b -m whisper-base.en -m kokoro -m flux2-klein \
    -m ggml-org/Qwen3-Reranker-0.6B-Q8_0-GGUF:qwen3-reranker-0.6b-q8_0.gguf
```

Fornax4j downloads the models the first time, about 17 GB in all, most of it `flux2-klein`. The sample looks for the
server at `http://127.0.0.1:54154`. Set `FORNAX_URL` (and `FORNAX_API_KEY`, if the server has a key) to use another.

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
OPENAI_API_KEY=... java -jar samples/fridge-to-table/target/fridge-to-table-0.1.0-SNAPSHOT.jar
```

Then open http://localhost:8080. To use another OpenAI model, add `--embabel.models.default-llm=<model>`. To use another
provider, swap `embabel-agent-starter-openai` in the [`pom.xml`](pom.xml) for that provider's Embabel starter.

### Everything on your computer

To use a chat model on the same Fornax4j server, add one to the server (`-m qwen3-4b`, say) and turn on the `local`
profile:

```sh
SPRING_PROFILES_ACTIVE=local java -jar samples/fridge-to-table/target/fridge-to-table-0.1.0-SNAPSHOT.jar
```

`CHAT_MODEL` picks another of the server's chat models (the default is `qwen3-4b`).

### The models for each step

Each step's model is set in [`application.yml`](src/main/resources/application.yml) under `fridge-to-table.models`. A
step with no model set uses the readiest model on the server that can do it (the `CapabilityRegistry` picks it). The
reranker is picked this way.

The dish's picture is drawn at `fridge-to-table.dish.size` (768, for 768×768) with `fridge-to-table.dish.steps`
sampling steps (12, as Fornax4j Studio uses for `flux2-klein`). The steps are most of what the picture costs: fewer
are faster and rougher. Leave `steps` empty for the model's own default, which is slower.

### Who reads it aloud

`fridge-to-table.speech.persona` in [`application.yml`](src/main/resources/application.yml) (or `PERSONA`) picks who
reads the recipe aloud. The default, `walter`, is a laid-back, warm cook. The chat model rewrites the recipe in his
words, from [`prompts/walter.txt`](src/main/resources/prompts/walter.txt), and the page shows his first line. When
the photo shows fewer than three kinds of ingredient, he says the fridge is a bit bare before he starts. He speaks in
`kokoro`'s `am_michael` voice (`fridge-to-table.speech.walter-voice`). With `plain`, the recipe is read as written, in
the speech model's default voice. Either way, the recipe on the page is the same.

## The API

The page uses an HTTP API, which any other client can use too:

- `POST /api/runs` starts a run. It takes multipart form data: a `photo` (PNG, JPEG, GIF or BMP), and either a `voice`
  note (a WAV) or a typed `request`. It answers `{"id": "..."}` at once.
- `GET /api/runs/{id}/events` streams the run as server-sent events. Each `step` event gives a step's state (`waiting`,
  `running`, `done`, `unavailable` or `skipped`), its model and, once done, what it did. A final `meal` event carries
  everything the run made, and a `failed` event says why a run stopped.
- `GET /api/media/{id}` serves a picture or a recording the run saved.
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
mvn -pl samples/fridge-to-table -am verify          # each action, and the API, against a stub Fornax4j server
cd samples/fridge-to-table/web && npm test          # the step list, the boxes, following a run, the WAV encoding
                                                    # and the Android app's paths: server address and its test, camera
```

Once the page is built and its packages are installed, `mvn verify` also runs the page in a headless Chrome or Chromium
(the one installed; `CHROME_PATH` picks another), at a phone's size, against the stub server.

The live test runs the whole flow, with the photo and voice note below, against a real server that has every model,
the chat model too:

```sh
fornax server -m qwen3-vl-4b -m whisper-base.en -m kokoro -m flux2-klein -m qwen3-4b \
    -m ggml-org/Qwen3-Reranker-0.6B-Q8_0-GGUF:qwen3-reranker-0.6b-q8_0.gguf
FORNAX_URL=http://127.0.0.1:54154 mvn -Pintegration-tests verify -pl samples/fridge-to-table
```

Another live test, `FindIngredientsIT`, needs only `qwen3-vl-4b`. It finds the ingredients in both photos below, three
times each: the foods in each are found, and no egg or cheese in the one that has none. It also checks that
`fridge-turned.jpg` has its boxes in the same places as `fridge.jpg`.

```sh
FORNAX_URL=http://127.0.0.1:54154 mvn -Pintegration-tests verify -pl samples/fridge-to-table -Dtest=FindIngredientsIT
```

## Credits

- The fridge photo, [`fridge.jpg`](src/test/resources/fridge.jpg), was made for this sample with FLUX.2 [klein] 4B
  (`flux2-klein`) on Fornax4j.
- [`fridge-turned.jpg`](src/test/resources/fridge-turned.jpg) is `fridge.jpg` stored on its side, with the EXIF tag
  that turns it upright, as a phone stores a photo.
- The photo of a home fridge with no eggs or cheese, [`fridge-at-home.jpg`](src/test/resources/fridge-at-home.jpg), was
  made for this sample with FLUX.2 [klein] 4B (`flux2-klein`) on Fornax4j.
- The voice note, [`request.wav`](src/test/resources/request.wav) ("Something quick and vegetarian for two, please.
  Nothing too spicy."), was spoken for this sample by Kokoro 82M (`kokoro`, voice `af_heart`) on Fornax4j.
- The cooking notes were written for this sample.
- The page's background picture, [`kitchen.webp`](web/src/kitchen.webp), was made for this sample with FLUX.2 [klein]
  4B (`flux2-klein`) on Fornax4j.
- The page follows Ionic's own React starter ([ionic-team/starters](https://github.com/ionic-team/starters),
  `react-vite`, MIT licence) for its use of Ionic: Ionic's palette and dark palette, a plain toolbar with a large title
  on iOS, and Ionic's lists, cards and round buttons. The warm off-white page, the terracotta primary colour, the warm
  cards with soft shadows and the larger type were written for this sample.
