# Changelog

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
