# Embabel Agent Capabilities

Models do more than chat and embed. This library gives Embabel agents images, speech, transcription, reranking and object detection,
with more capabilities to come: one interface per capability, a registry of which models can do what, and an agent tool for each.

Chat and embeddings stay on Embabel Agent's own `LlmService` and `EmbeddingService`.

## Modules

| Module | What it holds |
|---|---|
| `embabel-agent-capabilities` | `ImageGeneration`, `SpeechSynthesis`, `Transcription`, `Reranking`, `ObjectDetection`; `CapabilityRegistry`; `MediaStore`; the agent tools |
| `embabel-agent-capabilities-fornax` | `FornaxCapabilities`: all five from a [Fornax4j](https://fornax4j.org) server, and its model list |
| `embabel-agent-capabilities-autoconfigure` | Spring Boot auto-configuration |
| `embabel-agent-starter-capabilities` | The starter: auto-configuration plus the Fornax4j provider |

## Use

```xml
<dependency>
    <groupId>com.embabel.agent</groupId>
    <artifactId>embabel-agent-starter-capabilities</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>
```

```yaml
embabel:
  capabilities:
    fornax:
      url: http://127.0.0.1:54154   # a running `fornax server`
      api-key: ${FORNAX_API_KEY:}    # if the server has one
    media-directory: ./media         # where generated images and speech are saved
```

With a provider configured, each capability it offers gets a tool bean (`ImageTools`, `SpeechTools`,
`TranscriptionTools`, `ObjectDetectionTools`) to hand to an agent or a `PromptRunner`. A capability with more than one provider gets none: the
application picks one and registers its tool itself. `embabel.capabilities.tools: false` turns the tools off. Generated media is saved to the `MediaStore`, and the
agent works with its id. Tools take media back only by id, never by a path the agent supplies.

Or call a capability directly:

```kotlin
val images: List<Media> = imageGeneration.generateImages(ImageRequest("a brick kiln at dusk", width = 768))
val model = capabilityRegistry.preferred(Capability.SPEECH)   // loaded models first, then cold ones
```

Object detection finds the objects in a picture and where each one is, as a box in fractions of the picture's width
and height, so they can be marked on it at any size:

```kotlin
val found: List<DetectedObject> = objectDetection.detectObjects(DetectionRequest(picture, "qwen3-vl-4b", lookFor = listOf("cup")))
found.describe()   // "cup: left 16%, top 30%, right 37%, bottom 56%", one line per object
```

Its tool, `find_objects`, takes a picture saved in the `MediaStore` by its id.

Reranking has no agent tool: it's a retrieval step for code to call, after a vector search, say.

```kotlin
val best = reranking.rerank(RerankRequest("how hot is a kiln?", passages, topN = 5))   // best first
```

A model that can't run now (not loaded on a server started with `--load explicit`, or not enough memory) throws
`CapabilityUnavailableException`. The tools turn that into an answer the agent can read.

## Capabilities

Capability names match Fornax4j's `GET /v1/models`: `image`, `image_edit`, `speech`, `transcription`, `rerank`,
`song`, `stems`, `detection`, `segmentation`, and the rest. The registry keeps names it has no constant for.

| Capability | Interface | Fornax4j route |
|---|---|---|
| Image generation | `ImageGeneration` | `POST /v1/images/generations` |
| Text to speech | `SpeechSynthesis` | `POST /v1/audio/speech` |
| Speech to text | `Transcription` | `POST /v1/audio/transcriptions` |
| Object detection | `ObjectDetection` | `POST /v1/chat/completions`, a vision model on Qwen3-VL's 0–1000 grid (`qwen3-vl-4b`) asked for labelled boxes |
| Reranking | `Reranking` | `POST /v1/rerank` ([fornax4j#441](https://github.com/liberation-data/fornax4j/issues/441), not yet released) |
| Stem separation | to come | `POST /v1/audio/stems` ([fornax4j#442](https://github.com/liberation-data/fornax4j/issues/442)) |
| Songs | to come | `POST /v1/audio/songs` ([fornax4j#443](https://github.com/liberation-data/fornax4j/issues/443)) |
| Image editing | to come | `POST /v1/images/edits` ([fornax4j#444](https://github.com/liberation-data/fornax4j/issues/444)) |

## Build

```sh
mvn verify
```

The unit tests run against a stub server. The live tests (`*IT`) are left out of that run; to run them against a real
Fornax4j server, start one with an image, a speech and a transcription model, and give its address:

```sh
fornax server -m flux2-klein -m kokoro -m whisper-base.en
FORNAX_URL=http://127.0.0.1:54154 mvn -Pintegration-tests verify     # FORNAX_API_KEY too, if the server has a key
```

Reranking and object detection run when the server also has a reranker (`-m qwen3-reranker-0.6b`) or a vision model
(`-m qwen3-vl-4b`), and are skipped otherwise.

## License

Apache 2.0. See [LICENSE](LICENSE).
