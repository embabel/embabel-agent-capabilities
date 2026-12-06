# Embabel Agent Capabilities

Models do more than chat and embed. This library gives Embabel agents images, speech and transcription, with more
capabilities to come: one interface per capability, a registry of which models can do what, and an agent tool for each.

Chat and embeddings stay on Embabel Agent's own `LlmService` and `EmbeddingService`.

## Modules

| Module | What it holds |
|---|---|
| `embabel-agent-capabilities` | `ImageGeneration`, `SpeechSynthesis`, `Transcription`; `CapabilityRegistry`; `MediaStore`; the agent tools |
| `embabel-agent-capabilities-fornax` | `FornaxCapabilities`: all three from a [Fornax4j](https://fornax4j.org) server, and its model list |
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
`TranscriptionTools`) to hand to an agent or a `PromptRunner`. Generated media is saved to the `MediaStore`, and the
agent works with its id. Tools take media back only by id, never by a path the agent supplies.

Or call a capability directly:

```kotlin
val images: List<Media> = imageGeneration.generateImages(ImageRequest("a brick kiln at dusk", width = 768))
val model = capabilityRegistry.preferred(Capability.SPEECH)   // loaded models first, then cold ones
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
| Reranking, songs, stems, image edits | to come | as Fornax4j adds the routes |

## Build

```sh
mvn verify
```

## License

Apache 2.0. See [LICENSE](LICENSE).
