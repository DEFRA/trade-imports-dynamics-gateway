# Observability

## Publishing

`EmfMeterRegistry` publishes timers, distribution summaries, counters and gauges to CloudWatch as EMF once a minute (`aws.emf.step`), in the `aws.emf.namespace` namespace, with a meter's tags as its only dimensions. It does not publish function counters, function timers, long task timers or time gauges. A meter is registered, and so published, only when its name or a dot-separated prefix of it is enabled under `management.metrics.enable` in `application.yml`: `controller: true` lets through every `controller.*` meter.

`aws.emf.enabled` is the one switch for publishing. `aws.emf.environment` is blank on CDP, which leaves the EMF library to detect ECS and send to the platform's agent; set it to `Local` to write the EMF documents to stdout. With `aws.emf.enabled` false, as in the integration tests, only the cumulative registry below exists and nothing is published.

Every meter is also recorded in a cumulative in-memory registry, and the actuator's `/metrics` endpoint reads that one. `EmfMeterRegistry` is a step registry: a counter there holds only the last completed minute's count, so reading it through `/metrics` would show 0 for anything counted since. `MetricsConfig` puts both registries behind one composite `MeterRegistry`, marked `@Primary`, which is what the code injects.

## External-call metrics

Every call to a system outside the INS boundary is recorded by `ExternalCallRecorder`, which also keeps the call's outcome for `external.dependency.available`, as two meters, tagged `dependency` and `operation`:

- `external.call.duration`: a timer of how long the call took, published in milliseconds
- `external.call.failure`: a distribution summary of 1 for a failed call and 0 for a successful one, so its average is the failure rate

Each call is also logged as one line with the nested ECS fields `event.category` (`external-call`), `event.action` (`<dependency>/<operation>`), `event.outcome` and `event.duration` (nanoseconds), and a failure's `error.type` and `error.message`. `EcsEventEncoder` writes the fields CDP keeps nested, because CDP drops them flat.

| Dependency | Operation | Measured in |
|---|---|---|
| `azure-service-bus` | `send-message` | `QueueMessageSender`, which runs `ServiceBusSenderClient.sendMessage` through `ExternalCallRecorder.measure` |
| `sqs` | the SQS action in kebab case: `receive-message`, `delete-message`, `delete-message-batch`, `change-message-visibility`, `change-message-visibility-batch`, `get-queue-attributes`, `get-queue-url`, `start-message-move-task`, `purge-queue`; any other action is `other` | `SqsCallRecorder`, an AWS SDK `ExecutionInterceptor` on the one `SqsAsyncClient` |

`SqsCallRecorder` sees every SQS call the service makes, including the listener container's long polls and acknowledgements, and records an SDK call once, its retries counted in its duration. A long poll that finds nothing still takes up to its wait time, so a `receive-message` duration is not a latency.

## Other metrics

| Metric | Type | Tags | What it records |
|---|---|---|---|
| `external.dependency.available` | gauge | `dependency` | 1 after the dependency's most recent call succeeded, 0 after it failed; not published until it has been called. The listener polls SQS every few seconds, so `sqs` is always current; `azure-service-bus` changes only when a send happens |
| `notification.message` | counter | `outcome` (`forwarded`, `failed`), `schema.version` (`0.1.0`, `0.2.0`, `0.3.0`, `0.4.0`) | Each PIMS payload the listener maps and sends, per schema version. A failed 0.1.0 send fails the SQS message; a failed 0.2.0, 0.3.0 or 0.4.0 send is logged and not retried |
| `notification.error` | counter | `action` (`retry`, `discarded`) | Each SQS message the listener could not process: left for redelivery after a transient failure, or deleted after a permanent one |
| `sqs.queue.depth` | gauge | `queue` (`notification`, `notification-dlq`) | `ApproximateNumberOfMessages` on the source queue and on its dead-letter queue, read from SQS each time the gauge is published |
| `controller.<operation>.time`, `service.<operation>.time` | timer | `class`, `method`, `exception` | Each call to a `@Timed` endpoint or service method. The `sqs.queue.depth` gauge reads through the services, so each reading of it is a call too: `service.queueDepth.time` counts the `notification` gauge's reads as well as `GET /queue/notifications`, and `service.dlqDepth.time` counts the `notification-dlq` gauge's reads |
| `listener.notification.time` | timer | `class`, `method`, `exception` | Each SQS message the listener handles, all its sends included |
| `jvm.memory.committed`, `jvm.memory.used`, `jvm.memory.max` | gauge | `area`, `id` | JVM memory, in bytes |
| `jvm.threads.live`, `jvm.threads.peak` | gauge | — | JVM thread counts |

A message reaches the dead-letter queue when SQS redrives it after its last receive, which the gateway never sees, so `sqs.queue.depth{queue=notification-dlq}` above 0 is the signal that a message ran out of retries.

The counters are also readable per instance at `/metrics/<name>` as running totals since the task started, for example `/metrics/notification.message?tag=outcome:forwarded&tag=schema.version:0.1.0`. The performance tests read that one to count what the gateway forwarded.

## Logging

Logs go to stdout as ECS JSON through `EcsEventEncoder`, and CDP keeps only the fields it maps, so the service puts values in those fields and nowhere else:

- `event.*` (`event.reference`, `event.reason`, `event.category`, `event.action`, `event.outcome`, `event.duration`), `trace.id`, `user.id`, `http.request.method`, `http.response.status_code` and `url.path` are written nested.
- `tenant.message` carries the other values as text, such as `asbMessageId evt-1`, built by `NamedValuesText`. The Service Bus failure reason goes in `event.reason`. `asbMessageId` names the Service Bus message id and `sqsMessageId` the SQS message id.
- A transient Service Bus failure, a disposed sender, a non-transient failure (Service Bus refusing the message) and an unexpected send failure are logged at warn. The discard line that follows a non-retryable failure stays at error, so an alert on deleted messages still fires.
- A call recorded by `ExternalCallRecorder` writes a failure's `error.type` and `error.message` as key-value pairs. So does each `QueueMessageSender` line that classifies a failed send and rethrows it, because the place that handles the rethrown failure logs it whole. Any other failed call or unexpected error is logged with its throwable, and the encoder writes the flat `error.type`, `error.message` and `error.stack_trace` from it. A message is a fixed string with no value in it.
- A throwable whose message can quote the caller's input, such as a JSON parse failure on a notification body, is logged through `ExceptionWithoutInput`, which keeps the class and the stack but not the text.

The `.github/scripts` check runs CDP's log pipeline over every line the tests write to `target/ecs-logs` and fails the `Log check` job when a line holds a field CDP would drop. Run it after `./mvnw verify` with `npm --prefix .github/scripts run check`.

## Following a notification across services

`trace.id` comes from the `x-cdp-request-id` header, so it is on every line of a `POST /events` request. A notification that arrives over SQS carries no trace id: the backend publishes it from its outbox, outside any request. Follow it by its reference instead. The aggregate id, the SQS message group id, is `Imports.Notification.GBN-AG.<reference>`. Search `event.reference` for the bare `<reference>`. `event.reference` is on the `POST /events` receive line, the listener's receive and drop lines, the send lines, the best-effort failure line, and the retry and discard lines. The DLQ listing's "Could not parse body to read eventId" line carries `event.reference` too. The external-call line and the exception handler's lines do not carry it. An aggregate id without the prefix is logged whole. The aggregate id is also the Service Bus `sessionId`.

Each send's Service Bus `messageId` is the event id for 0.1.0, and the event id with `-v2`, `-v3` or `-v4` appended for 0.2.0, 0.3.0 and 0.4.0. An event with no event id falls back to the SQS deduplication id, and then to a random UUID.
