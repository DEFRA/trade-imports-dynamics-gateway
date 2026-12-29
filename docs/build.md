# Build

## Dependencies

- `dependency:analyze-only` (execution `declared-dependencies`) runs before the tests and fails the build on a declared dependency nothing uses, or a used one the pom does not declare. A starter is an empty jar that only brings other libraries in, so the check always reports it unused: each starter the service runs on is listed by name in the ignore list, with springdoc's starter, which brings code in at run time. `mssql-jdbc` is listed too: no test imports it, but Testcontainers loads it by name to check SQL Server is up before the Service Bus emulator starts. A starter added to the pom fails the build until it is listed too. The libraries those starters and the declared AWS and Azure clients bring are ignored when used undeclared. A new library goes in the pom, and only goes in an ignore list when the same holds for it. It skips when `maven.test.skip` is set, because test-scope dependencies would then look unused.

## Test container images

- Each image an integration test starts is named once, in `src/test/resources/containers/<name>.Dockerfile`, a single `FROM` line Dependabot's `docker` ecosystem moves. Tests read it with `ContainerImages.named("<name>")`, and the `containerImageFromDockerfile` Checkstyle rules refuse an image written in Java: a string passed to a container's constructor, `DockerImageName.parse` or `RemoteDockerImage`, and any string shaped like `owner/name:tag`, `owner/name@sha256:…` or `name:latest`, wherever it is. A bare official image such as `"mongo:7.0"` is not caught by shape, because `host:port` strings look the same. `ContainerImagesTest` fails on a missing tag, on `latest`, and on a tag that is only a major or a major and minor, such as `7.0`, because the image behind it changes with each patch release.
- Floci runs the version the workspace stack pins in `docker/stack/infrastructure.compose.yml`, so the tests and the stack agree on AWS behaviour.
- SQL Server, which backs the Service Bus emulator, runs `2022-CU14-ubuntu-22.04`. The workspace stack runs `2022-latest`, so the two can differ until the stack pins the same tag.
- Squid runs the release `latest` pointed at when it was pinned, `6.6-24.04_beta`, where `_beta` is Ubuntu's release channel, not a Squid beta. The `7.2-26.04` image does not log the line the tests wait for, so moving to it is a change to the test, not a tag bump.
