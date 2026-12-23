<img src="docs/banner.jpg" alt="Embabel Agent Capabilities: Embabel + Fornax4j" width="100%">

# Embabel Agent Capabilities

**Status: incubating.** APIs may change between 0.x releases.

Models do more than chat and embed. This library gives [Embabel](https://github.com/embabel/embabel-agent) agents
pictures, speech, transcription, reranking and object detection, with one interface per capability, a registry of
which models can do what, and agent tools.

Chat and embeddings stay on Embabel Agent's own `LlmService` and `EmbeddingService`. This library covers the rest.
Embeddings can now come through Fornax4j too: `FornaxEmbeddingService` is an `EmbeddingService` over a Fornax4j
embedding model, set by `embabel.capabilities.fornax.embedding.model` ([Embeddings](#embeddings)).

The first provider is [Fornax4j](https://fornax4j.org), which runs the models on your own hardware. A capability is
an interface, so another provider can stand in without changing the agent.

## In your JVM, or on a Fornax4j Server

The same agent code runs the models in one of two places. By default they run inside your JVM, on this machine's GPU,
with nothing else to install. Set one URL and they run on a Fornax4j Server instead: one shared by several apps, or on
another machine.

<table>
<tr><th>In-process (the default)</th><th>On a Fornax4j Server</th></tr>
<tr><td>

```yaml
embabel:
  capabilities:
    fornax: {}   # no url
```

</td><td>

```yaml
embabel:
  capabilities:
    fornax:
      url: http://127.0.0.1:54154
      api-key: ${FORNAX_API_KEY:}
```

</td></tr>
</table>

Run in-process to prototype on your own machine, for a single user, and with small models. Use a server for shared
use, bigger models or a dedicated GPU box, or to use the models already loaded in Fornax4j Studio. [Use](#use) has the setup for each.

## What you can do

| Capability | Interface | Agent tool | Fornax4j model |
|---|---|---|---|
| Make a picture from a description | `ImageGeneration` | `ImageTools` | an image model (`flux2-klein`, `z-image-turbo`) |
| Read text aloud | `SpeechSynthesis` | `SpeechTools` | a speech model (`kokoro`) |
| Write down what was said | `Transcription` | `TranscriptionTools` | a transcription model (`whisper-base.en`) |
| Find and box the objects in a picture | `ObjectDetection` | `ObjectDetectionTools` | a chat model with vision (`qwen3-vl-4b`) |
| Put passages in order of relevance | `Reranking` | none: a retrieval step for code | a reranker (Qwen3-Reranker) |
| Turn text into vectors ([Embeddings](#embeddings)) | Embabel Agent's `EmbeddingService` (`FornaxEmbeddingService`) | none: Embabel's RAG uses it | an embedding model (`bge-m3`) |

The provider calls Fornax4j's Java API, `fornax-api`, which is the same in both places. Next, as the library catches
up with what Fornax4j already does: image editing, songs and stem separation. A dedicated detection model
([fornax4j#751](https://github.com/liberation-data/fornax4j/issues/751)) will fill `ObjectDetection` with no change to
the agent.

## Try it: the sample

[Fridge to Table](samples/fridge-to-table) turns photos of your fridge and a request, typed or spoken, into a meal,
with one Embabel agent that uses every capability:

1. Transcription writes down your voice note.
2. Object detection finds and boxes the ingredients.
3. Reranking picks the most relevant tips from the sample's cooking notes.
4. The chat model plans a recipe.
5. Speech reads the recipe aloud.
6. Image generation draws the dish, which the page shows when it comes.

Every model but the chat model runs on Fornax4j. The chat model can be any model Embabel supports. Run it either way:

```sh
java -jar samples/fridge-to-table/target/fridge-to-table-0.3.0.jar                 # in-process
java -jar samples/fridge-to-table/target/fridge-to-table-0.3.0.jar \
    --embabel.capabilities.fornax.url=http://127.0.0.1:54154                                # on a Fornax4j Server
```

Its [README](samples/fridge-to-table/README.md) has the build steps and the models.

## Use

The library is not on Maven Central. Releases are published to Embabel's repository, so add it to your `pom.xml`:

```xml
<repository>
    <id>embabel-releases</id>
    <url>https://repo.embabel.com/artifactory/libs-release</url>
</repository>
```

### In-process: add the starter

```xml
<dependency>
    <groupId>com.embabel.agent</groupId>
    <artifactId>embabel-agent-starter-capabilities</artifactId>
    <version>0.3.0</version>
</dependency>
```

That's all. With no `embabel.capabilities.fornax.url`, the models run in your JVM. The starter brings Fornax4j's
engines (`org.fornax4j:fornax`) and `org.fornax4j:fornax-natives`, whose POM picks the GPU natives for the machine
that builds: `fornax-natives-linux-x86_64-vulkan` on Linux x86-64, `fornax-natives-macos-aarch64-metal` on Apple
silicon. Only that one jar comes. Maven picks it by profile; Gradle doesn't read Maven profiles, so with Gradle name
the platform's jar yourself, at the version Fornax4j's BOM names (the natives have a version of their own, and
Fornax4j refuses to load natives built from other native sources than its own):

```kotlin
implementation(platform("org.fornax4j:fornax-bom:0.4.4"))
runtimeOnly("org.fornax4j:fornax-natives-linux-x86_64-vulkan")   // or fornax-natives-macos-aarch64-metal
```

Fornax4j needs Java 22 or newer, for the Foreign Function & Memory API; that holds for the provider in either place,
since `fornax-api` is built for it ([Java 21 for server mode](https://github.com/embabel/embabel-agent-capabilities/issues/41) is planned). The JVM lets Fornax4j load its native libraries only when told to. Start the application with
`--enable-native-access=ALL-UNNAMED`: in `java` itself, the Spring Boot plugin's `jvmArguments`, and Surefire's
`argLine`, or as `Enable-Native-Access: ALL-UNNAMED` in an executable jar's manifest. The sample does all of these.

Fornax4j is GPU-first: it runs on Vulkan (Linux) and Metal (macOS), and refuses the CPU backend unless
`-Dfornax.allowCpu=true` says to use it. For HIP or CUDA, build Fornax4j's native libraries yourself and point it at
them with `-Dfornax.library.path=<dir>`.

A model a request names is downloaded into the default Hugging Face cache on its first use. The log names it and its
size before the download, and says when it is done, so a first call isn't silent for minutes:

```
Downloading flux2-klein (12.5 GB) into the Hugging Face cache before its first use
Downloaded flux2-klein (12.5 GB) in 410 s
```

The application has one `Fornax` bean, which every capability shares, and which closes with the application,
unloading its models. Each `Fornax` keeps its own memory budget, so open no second one: inject the bean. The budget is
Fornax4j's own default, worked out from this machine's memory. A model loads on its first call, and is unloaded when
it has been idle for 15 minutes or another needs the room.

### On a Fornax4j Server

Set the server's address, and its key if it has one:

```yaml
embabel:
  capabilities:
    fornax:
      url: http://127.0.0.1:54154      # a running `fornax server`
      api-key: ${FORNAX_API_KEY:}       # sent only over https, or over http to this machine
```

The models then run on that server, which loads them, keeps them and downloads them as its own options say. See
[In your JVM, or on a Fornax4j Server](#in-your-jvm-or-on-a-fornax4j-server) for when to use one.
`embabel.capabilities.fornax.mode` (`in-process` or `server`) overrides the choice the URL makes: `mode: server` with
no URL stops the application at startup with an error that says so. An application can also give its own
`FornaxConfig` bean, to put some models on another server, say, or to wait for a server less long than Fornax4j's
defaults: 10 seconds to connect, an hour for a reply to begin, and 5 minutes for each next byte of one. A server
waited for past one of them is a `FornaxException` with the code `server_unreachable`.

A picture can be stopped part-way: interrupt the thread waiting in `generateImages` (as cancelling a job does), and
the call fails at once with a `CancellationException`, the thread's interrupt kept, and the drawing stops at its next
step, in-process or on a Fornax4j Server 0.4.4 or later. An older server draws the picture to its end. An interrupted
call returns no images, even ones that had just come.

### Server only: leave out the engines

An application that only uses a server needs none of the engines or natives (about 126 MB for the natives alone).
Either depend on the provider and the auto-configuration without the starter:

```xml
<dependency>
    <groupId>com.embabel.agent</groupId>
    <artifactId>embabel-agent-capabilities-autoconfigure</artifactId>
    <version>0.3.0</version>
</dependency>
<dependency>
    <groupId>com.embabel.agent</groupId>
    <artifactId>embabel-agent-capabilities-fornax</artifactId>   <!-- needs only org.fornax4j:fornax-api -->
    <version>0.3.0</version>
</dependency>
```

or keep the starter and exclude them:

```xml
<dependency>
    <groupId>com.embabel.agent</groupId>
    <artifactId>embabel-agent-starter-capabilities</artifactId>
    <version>0.3.0</version>
    <exclusions>
        <exclusion>
            <groupId>org.fornax4j</groupId>
            <artifactId>fornax</artifactId>
        </exclusion>
        <exclusion>
            <groupId>org.fornax4j</groupId>
            <artifactId>fornax-natives</artifactId>
        </exclusion>
    </exclusions>
</dependency>
```

Either way, set `embabel.capabilities.fornax.url`. Without it, the application would run the models in-process, and
stops at startup saying that no Fornax4j engine is on the classpath.

### Tools, media and code

Each capability but reranking comes with an agent tool, ready to use: hand it to an agent or a `PromptRunner`. If two
providers offer the same capability, there is no tool for it: pick one and register its tool yourself. To build your
own tools instead, set `embabel.capabilities.tools: false`.

Media the tools make or read is kept in the `MediaStore` (`embabel.capabilities.media-directory`, a folder in the
system's temp directory by default), and the agent works with its id. The tools take media back only by id, never by a
path the agent supplies.

Or call a capability from code:

```kotlin
val pictures = imageGeneration.generateImages(ImageRequest("a bowl of green curry", width = 768))
val found = objectDetection.detectObjects(DetectionRequest(photo))    // labels and boxes
val foods = objectDetection.detectObjects(DetectionRequest(photo, kind = "foods"))   // only the foods it sees
val best = reranking.rerank(RerankRequest("how do I keep basil fresh?", passages, topN = 3))
val model = capabilityRegistry.preferred(Capability.SPEECH)          // loaded models first, then cold ones
```

`preferred` picks the readiest model: one loaded now before one being loaded, before one that loads on its first
call. In-process, that is the models loaded in this JVM first, then the others on disk. A request that names no model
gets the readiest the same way; one that names a model not on disk yet downloads it first, in-process.

A model that can't run now throws `CapabilityUnavailableException`, and the tools turn that into an answer the agent
can read and pass on. That is a model too big for the memory free, a model too big for the disk free to download it,
or, on a server started with `--load explicit` (a server option, with no in-process meaning), a model not loaded
there. Fornax4j's other errors are a `FornaxException`, with Fornax4j's own as its cause. A model whose computation
failed part-way (`FornaxException.MODEL_FAILED`) is loaded again by Fornax4j on the next call; it isn't retried for
you.

### Embeddings

Name a Fornax4j embedding model, and the application has a `FornaxEmbeddingService` for it: Embabel Agent's own
`EmbeddingService`, which Embabel uses like any other, named after the model, with provider
`fornax`. It runs where the other models do, in-process or on the Fornax4j Server. It sits beside any other
`EmbeddingService` the application has, such as Embabel's own, and stands back only for a `FornaxEmbeddingService` of the
application's; Embabel picks among them by name, as with `embabel.models.default-embedding-model: bge-m3`.

```yaml
embabel:
  capabilities:
    fornax:
      embedding:
        model: bge-m3          # unset or blank: no FornaxEmbeddingService
        dimensions: 1024       # optional: else learned from the first vector; vectors of another length are refused
```

The model is opened on the first embed, not at startup, so an application starts while its server is down; in-process,
it is downloaded before its first embed, as the other models are. From code, `fornaxCapabilities.embeddingService("bge-m3")`
gives one, or `FornaxEmbeddingService(fornax.embedder("bge-m3"))` over a Fornax4j `Embedder` you have.

The service closes with the application, before the `Fornax` does: it refuses new embeds with an
`IllegalStateException`, and waits up to `FornaxEmbeddingService.CLOSE_WAIT` (5 s) for those running, so that they
finish before the `Fornax` unloads their model. If one runs longer, it stops waiting, says so in the log, and leaves
the model to the `Fornax`, which closes as it always does.

## Models

The registry reads which models offer what from Fornax4j, so nothing is hard-coded: in-process, the models of
Fornax4j's catalog on disk; on a server, the models it serves. In-process, a model named by its Hugging Face file
(`ggml-org/Qwen3-Reranker-0.6B-Q8_0-GGUF:qwen3-reranker-0.6b-q8_0.gguf`, say) isn't listed, even on disk: name it in
the request. Capability names match Fornax4j's: `image`, `image_edit`, `speech`,
`transcription`, `rerank`, `chat`, `vision`, `language`, `word_times`, and the rest. The registry keeps names it has
no constant for.

Transcription takes a WAV of any sample size and channel count; Fornax4j's transcriber takes no prompt, so
`TranscriptionRequest.prompt` is left out, and the language goes only to a model that is told one (Whisper's). The
transcript's segments are its words, each with its times, for a model that times them.

Object detection today asks a vision model for boxes and reads its answer in Qwen3-VL's format: boxes on a 0 to 1000
grid over the picture. A model that answers on another grid would put its boxes in the wrong place, so name a Qwen3-VL
model (`DetectionRequest(photo, model = "qwen3-vl-4b")`, say). Its boxes carry no score. The picture goes to the model
as a PNG, the one picture type Fornax4j's chat takes.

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

The unit tests need no GPU and no models: the provider runs against a stub Fornax4j Server, through `fornax-api`'s own
server client, and against a fake in-process engine. The live tests (`*IT`) are left out of that run, and run in
either place.

On a Fornax4j Server (0.4.0 or later), started with the models they use; give its address in `FORNAX_URL` (and
`FORNAX_API_KEY`, if it has a key):

```sh
fornax server -m flux2-klein -m kokoro -m whisper-base.en -m qwen3-vl-4b   # plus a reranker for its test
FORNAX_URL=http://127.0.0.1:54154 mvn -Pintegration-tests verify
```

In-process, in the test's own JVM. They load `flux2-klein`, `kokoro`, `whisper-base.en` and the 0.6B Qwen3 reranker
onto this machine's GPU, downloading them first if they aren't on disk, and use `qwen3-vl-4b` if it is on disk. Run them
alone on the GPU, not beside a server holding the same models:

```sh
FORNAX_IN_PROCESS=true mvn -Pintegration-tests verify
```

## License

Apache 2.0. See [LICENSE](LICENSE).
