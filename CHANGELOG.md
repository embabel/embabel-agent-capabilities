# Changelog

## 0.3.1

**Embeddings through Fornax4j.** `FornaxEmbeddingService` is an Embabel Agent `EmbeddingService` over any Fornax4j
`Embedder`, with the provider `fornax`, in your JVM or on a Fornax4j Server (#57).

- Set `embabel.capabilities.fornax.embedding.model` and a `fornaxEmbeddingService` bean is registered beside Embabel's
  other embedding services; `embabel.models.default-embedding-model` picks among them by name. Nothing is registered
  without the property.
- Dimensions come from `embabel.capabilities.fornax.embedding.dimensions`, or are learned from the first vector.
- The model opens on the first embed, not at startup, so a server that is down at startup is fine, and a failed open
  is tried again on the next embed.
- A reply of the wrong shape (vector count, a length other than the dimensions, mixed lengths) is refused as
  `FornaxException(UNEXPECTED_REPLY)`.
- `close()` refuses new embeds and waits up to 5 s for those running. It leaves the model to the `Fornax`: close the
  service first, as Spring does, and they can finish before the `Fornax` closes.

No change is needed to move from 0.3.0. Fornax4j stays at 0.4.4 as the version this library is built and tested
against; a later 0.4.x can be pinned over it.

## 0.3.0

**Cancelling a picture stops the drawing.** Interrupting a thread waiting on `generateImages` fails the call at once
with a `CancellationException`, keeps the interrupt and returns no images. The drawing stops at its next step, in your
JVM or on a Fornax4j Server 0.4.4 or later; an older server answers as before and draws to the end.

**Needs Fornax4j 0.4.4.** To move from 0.2.x:

- Raise Fornax4j to 0.4.4 wherever you pin it. Since 0.4.4 its natives carry a version of their own, and Fornax4j
  refuses natives built from other native sources (the 0.4.0 natives the 0.2.0 notes asked you to pin included). Import
  `org.fornax4j:fornax-bom:0.4.4` and give `fornax-natives-*` no version, as the README's Gradle snippet now does.
  Maven builds through the starter need no change.
- If you implement Fornax4j's `ImageMaker` yourself, add `generateAsync(ImageRequest, Consumer<Progress>)`, which is
  now the abstract method (`generateAsync(ImageRequest)` became a default).

Also, from Fornax4j 0.4.0 to 0.4.4:

- In your JVM, a model that isn't loaded (models loaded only on request) is now a `CapabilityUnavailableException` with
  code `model_not_loaded`, as a server's 409 already was.
- In your JVM, pictures (and video, songs and stems) wait between their steps while chat, embeddings, speech or live
  transcription run on the same GPU, and one picture runs on a device at a time, so concurrent `generateImages` calls
  queue. `-Dfornax.gpu.lingerMs` and `-Dfornax.gpu.maxParkMs` tune this.
- An exception type a worker process doesn't register arrives as Fornax4j's `WorkerException`; through this library it
  is still a `FornaxException` with no code.
- API keys are held as secrets inside fornax-api and no longer print in logs or exceptions.

## 0.2.0

**Breaking: needs Fornax4j 0.4.0.** Fornax4j 0.4.0 moved its packages from `org.liberationdata.fornax` to
`org.fornax4j`, and this release is built on them. It doesn't run with Fornax4j 0.3.x, in your JVM or against a
Fornax4j Server. To move from 0.1.x:

- Raise Fornax4j to 0.4.0 wherever you pin it, the natives included (`org.fornax4j:fornax-natives-*:0.4.0`), and run a
  Fornax4j Server 0.4.0 or later if you use one.
- Change any `org.liberationdata.fornax` import of your own to `org.fornax4j` (a `FornaxConfig` bean, say).

Also in this release:

- The README names Fornax4j's client timeouts (10 seconds to connect, an hour for a reply to begin, 5 minutes for each
  next byte) and how to set your own with a `FornaxConfig` bean. A call that runs past one fails with a
  `FornaxException` whose code is `server_unreachable`, and the message names the timeout.
- The library and the sample are marked incubating.

## 0.1.0

The first release.
