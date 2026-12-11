<img src="docs/banner.jpg" alt="Embabel Agent Capabilities: Embabel + Fornax4j" width="100%">

# Embabel Agent Capabilities

Models do more than chat and embed. This library gives [Embabel](https://github.com/embabel/embabel-agent) agents
pictures, speech, transcription, reranking and object detection, with one interface per capability, a registry of
which models can do what, and an agent tool for each.

Chat and embeddings stay on Embabel Agent's own `LlmService` and `EmbeddingService`. This library covers the rest.

The first provider is [Fornax4j](https://fornax4j.org), which runs the models on your own computer. A capability is an
interface, so another provider can stand in without changing the agent.

## What you can do

| Capability | Interface | Agent tool | Fornax4j route |
|---|---|---|---|
| Make a picture from a description | `ImageGeneration` | `ImageTools` | `POST /v1/images/generations` |
| Read text aloud | `SpeechSynthesis` | `SpeechTools` | `POST /v1/audio/speech` |
| Write down what was said | `Transcription` | `TranscriptionTools` | `POST /v1/audio/transcriptions` |
| Find and box the objects in a picture | `ObjectDetection` | `ObjectDetectionTools` | `POST /v1/chat/completions`, with a vision model |
| Put passages in order of relevance | `Reranking` | none: a retrieval step for code | `POST /v1/rerank` |

Next, as the library catches up with routes Fornax4j already serves: image editing (`/v1/images/edits`), songs
(`/v1/audio/songs`) and stem separation (`/v1/audio/stems`). A dedicated detection route
([fornax4j#751](https://github.com/liberation-data/fornax4j/issues/751)) will let faster detection models fill
`ObjectDetection` with no change to the agent.

## Try it: the sample

[Fridge to Table](samples/fridge-to-table) turns photos of your fridge and a request, typed or spoken, into a meal,
with one Embabel agent that uses every capability:

1. Transcription writes down your voice note.
2. Object detection finds and boxes the ingredients.
3. Reranking picks the most relevant tips from the sample's cooking notes.
4. The chat model plans a recipe.
5. Speech reads the recipe aloud.
6. Image generation draws the dish, which the page shows when it comes.

Every model runs on your computer through Fornax4j, except the chat model, which can be any model Embabel supports.

## Use

```xml
<dependency>
    <groupId>com.embabel.agent</groupId>
    <artifactId>embabel-agent-starter-capabilities</artifactId>
    <version>0.1.0</version>
</dependency>
```

```yaml
embabel:
  capabilities:
    fornax:
      url: http://127.0.0.1:54154   # a running `fornax server`
      api-key: ${FORNAX_API_KEY:}    # if the server has one
    media-directory: ./media         # where pictures and speech are saved
```

With a provider configured, each capability it offers gets a tool bean to hand to an agent or a `PromptRunner`. A
capability offered by more than one provider gets none: the application picks one and registers its tool itself.
`embabel.capabilities.tools: false` turns the tools off, for an application that builds its own.

Media the tools make or read is kept in the `MediaStore`, and the agent works with its id. The tools take media back only
by id, never by a path the agent supplies.

Or call a capability from code:

```kotlin
val pictures = imageGeneration.generateImages(ImageRequest("a bowl of green curry", width = 768))
val found = objectDetection.detectObjects(DetectionRequest(photo))    // labels and boxes
val foods = objectDetection.detectObjects(DetectionRequest(photo, kind = "foods"))   // only the foods it sees
val best = reranking.rerank(RerankRequest("how do I keep basil fresh?", passages, topN = 3))
val model = capabilityRegistry.preferred(Capability.SPEECH)          // loaded models first, then cold ones
```

A model that can't run now (not loaded on a server started with `--load explicit`, or short of memory) throws
`CapabilityUnavailableException`. The tools turn that into an answer the agent can read and pass on.

## Models

The registry reads which models offer what from Fornax4j's `GET /v1/models`, so nothing is hard-coded. Capability
names match that listing: `image`, `image_edit`, `speech`, `transcription`, `rerank`, `vision`, `detection`, `song`,
`stems`, `segmentation`, and the rest. The registry keeps names it has no constant for.

Object detection today asks a vision model for boxes and reads its answer in Qwen3-VL's format: boxes on a 0 to 1000
grid over the picture. A model that answers on another grid would put its boxes in the wrong place, so name a Qwen3-VL
model (`DetectionRequest(photo, model = "qwen3-vl-4b")`, say). Its boxes carry no score.

Boxes are on the picture as it is shown. A phone often stores a photo on its side, with an EXIF tag that says how to
turn it; browsers turn it, but a model reads the stored pixels. So a JPEG whose tag says to turn it is turned before the
model sees it. Turn it yourself with `Media.upright()` before you draw on it or show it, and use the turned picture from
then on: it is saved again as a JPEG without its EXIF, which also leaves out the photo's other metadata, such as where
it was taken.

A vision model asked to find a thing by name (`lookFor`) tends to box something for it, even when it isn't in the
picture. When the picture may hold any of many things, give a `kind` instead, such as `foods` or `tools`: the model first
names the things of that kind it sees, at most 20, then boxes only those. Each box is labelled with the name the model
first gave (`carrot`, even where it boxes `carrots`), and a box labelled with any other name is left out. That is two
calls to the model instead of one, and none for boxes when it sees nothing of the kind. A box the model repeats exactly
(once named as it was first given) is kept once, whichever way it is asked. To merge what several pictures found,
`DetectedObject.sameKind(a, b)` says whether two labels name the same kind by the rule the names are matched with: alike
in any case and spacing, or one with `s` or `es` added (`carrot` and `Carrots`), while `pepper` and `green pepper` are
two kinds.

## Build

```sh
mvn verify
```

The unit tests run against a stub server. The live tests (`*IT`) are left out of that run. To run them against a real
Fornax4j server (0.3.13 or later), start one with the models they use and give its address:

```sh
fornax server -m flux2-klein -m kokoro -m whisper-base.en -m qwen3-vl-4b   # plus a reranker for its test
FORNAX_URL=http://127.0.0.1:54154 mvn -Pintegration-tests verify     # FORNAX_API_KEY too, if the server has a key
```

## Credits

Banner background made with OpenAI gpt-image.

## License

Apache 2.0. See [LICENSE](LICENSE).
