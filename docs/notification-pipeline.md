# Notification pipeline: design notes

Why the SQS-to-ASB pipeline behaves as it does. The README covers configuration and the API.

## Message ids

- The ASB `MessageId` is the body's `eventId`. Without one it is the SQS `MessageDeduplicationId`, and without either a fresh UUID. The DLQ API shows the same id.
- The body's `eventId` wins over the SQS header because a DLQ replay can carry a different SQS deduplication id from the original delivery, and the ASB id must stay the same across retries and replays.
- The id is never taken from the aggregate id. Every event of one aggregate shares that id, so distinct events would look like duplicates.
- ASB duplicate detection (`RequiresDuplicateDetection`) is off on the queue, so today the id serves as a stable trace id. A stable id means duplicate detection would work unchanged if it were switched on.

## PIMS versions

- Each external event is published four times, as PIMS v0.1.0, v0.2.0, v0.3.0 and v0.4.0, so PIMS can move to a newer version when it is ready. The v0.2.0, v0.3.0 and v0.4.0 copies' ASB `MessageId` is the same id with `-v2`, `-v3` or `-v4` appended. All four go to the same session, in that order.
- v0.1.0 is published first. A v0.2.0, v0.3.0 or v0.4.0 mapping or publish failure is logged with the schema version, counted as failed (the `notification.message` meter in [observability.md](observability.md#other-metrics)) and never fails or retries the SQS message, because a redelivery would send v0.1.0 a second time. One failing does not stop the other.
- Each version stamps its own `schemaVersion` and `schemaUri` instead of passing on the incoming event's values. PIMS tells the streams apart by these values.
- v0.1.0, v0.2.0 and v0.3.0 each have their own records (`pims/gbnag`, `pims/gbnagv2`, `pims/gbnagv3`), event (`PimsEventV1`, `PimsEventV2`, `PimsEventV3`) and mappers (`Pims*Mapper`, `Pims*MapperV2`, `Pims*MapperV3`), even where a newer version only adds fields to an older one. A change for one of them never touches another. These copies are deliberate, so `sonar.cpd.exclusions` in `pom.xml` leaves the per-version records, events and mappers out of SonarCloud's duplication check. Every other SonarCloud rule still applies to them.
- v0.4.0 differs from v0.3.0 only in that its exchanged document has no `issuer`, so it has its own event (`PimsEventV4`), `PimsEventMapperV4`, `PimsGbnAgDataMapperV4` and `pims/gbnagv4`, which holds only `PimsExchangedDocument` and `PimsGbnAgData`. Every other v0.4.0 record and mapping rule is the v0.3.0 one (`pims/gbnagv3`, `PimsConsignmentMapperV3`, `PimsCommonMapperV3`), so a change to one of those rules changes both versions. When PIMS has moved off a version, that version is retired by deleting its event, its `PimsPayloadMapper` method and its line in `NotificationSqsListener`, and its records and mappers unless a later version uses them.
- The envelope records (actor, status change, metadata) are the same in every version, so `PimsEnvelopeMapper` maps them once. `PimsCommonMapperV2` and `PimsCommonMapperV3` do the same for the records that several mappers of their version share, and v0.4.0 uses `PimsCommonMapperV3`. Neither has dependencies, so every mapper can inject them without a bean cycle. `PimsMapperSupport` holds static helpers with no domain meaning.

## Fields

- The v0.1.0 records leave out every field the backend outbox never fills. `finalDestinationLocation` is left out because the v0.1.0 schema has no such field.
- In v0.1.0, `applicableClassification` on a trade line item is a single object: the backend sends exactly one, and the mapper takes the first.
- In v0.2.0 and v0.3.0, a trade line item has no `typeCode` or `urlId`: they are resolved downstream from CN-code reference data. In v0.2.0 an exchanged document has no `issuer`, a referenced document carries only type code, identifier and issue date, and the origin country has no `regionOfOriginCode`. v0.3.0 adds the referenced document's `urlId`, which names the document-type list, and passes the region of origin code through. No message the gateway sends carries an `issuer`: v0.3.0 messages leave it out and the v0.4.0 schema drops it. See `schemas/profiles/imports/gb/pims/gbn-ag-pims-v0.2.0-changes.md`, `gbn-ag-pims-v0.3.0-changes.md` and `gbn-ag-pims-v0.4.0-changes.md` in `trade-imports-schemas`.
- A backend released before the issuer was removed still sends `exchangedDocument.issuer`. The gateway accepts it and sends it in no stream, so the gateway and the backend can deploy in either order. The service binds with Spring Boot's own Jackson mapper, which drops any other unknown property rather than failing the message, so a field the backend adds never stops a stream. The unit tests build a bare `ObjectMapper`, which does fail on one, so they are what holds the inbound records to the keys the event carries.
- The inbound exchanged document's `versionId` is a string, as the GBN-AG contract types it, and every PIMS schema types it an integer, so `PimsMapperSupport.toInteger` converts it in each version's data mapper. A value that is not a number is a contract break and fails the message before any stream is sent: the v0.1.0 mapping throws, which counts that stream as failed, and the failure carries no retry classification, so `NotificationErrorHandler` deletes the message rather than leaving it for SQS to redeliver.
- The origin country's subdivision is the one with UNCL3227 location function `106`, which the code list calls "Region of origin": the country subdivision the goods came from. It is not the region of origin code, which is a disease zone.
- Where the schema requires a list to have at least one item (`minItems: 1`), the record component uses `@JsonInclude(NON_EMPTY)`, so an empty list is left out rather than sent as `[]`. Mappers always return an empty list, never null.

## Errors and retries

- `QueueMessageSender` classifies a failed send. A transient `ServiceBusException` or a disposed sender is retryable; anything else is not.
- Spring Cloud AWS wraps listener failures, so `NotificationErrorHandler` walks the cause chain to find the classification.
- Retryable: the handler rethrows, the message is not acknowledged, and SQS redelivers it after the visibility timeout. After `maxReceiveCount` receives SQS moves it to the DLQ.
- Not retryable: the handler returns normally, so the message is acknowledged and deleted.
- The listener logs the SQS receive count, in `tenant.message`, on every receipt, so a failing message's progress towards the DLQ is visible. SQS moves it to the DLQ itself, so the gateway writes no log at that moment.
- `AwsConfig` always builds the SQS client itself, so it can set its retry mode and timeout, add the call recorder and, when an override is set, the endpoint override, which Spring Cloud AWS applies only through its own properties.
- The listener's `maxMessagesPerPoll` equals its `maxConcurrentMessages`, because Spring Cloud AWS requires the poll batch to be no larger than the concurrency ceiling, and fetching more messages than can be processed at once gains nothing.

## Queue configuration

- The default profile, the one CDP runs, builds the queue addresses from the two variables cdp-app-config sets, which name the queue without its suffix: the source queue URL is `NOTIFICATION_SQS_QUEUE_URL` with `.fifo` appended, the DLQ URL is the same with `-deadletter.fifo`, and the DLQ ARN is `NOTIFICATION_SQS_ARN` with `-deadletter.fifo`.
- The integration tests and the workspace stack run other profiles, which set their own queue addresses, so only `CdpEnvironmentBindingTest` and `DefaultProfileIT` read the default profile's queue settings. `CdpEnvironmentBindingTest` binds the values cdp-app-config holds for dev and checks the three addresses it builds. `DefaultProfileIT` boots the service on those variable names against Floci and checks the listener starts on the `.fifo` queue.

## AWS SDK HTTP clients

- The gateway calls AWS only through the async `SqsAsyncClient`, and `AwsConfig` sets Netty (`netty-nio-client`) as its HTTP client rather than leaving the SDK to pick one from the classpath.
- No sync AWS client is built, so the pom excludes the sync HTTP client the `sqs` module brings at runtime (`apache5-client`, and with it Apache HttpClient 5). A mismatched `httpclient5` and `httpcore5` therefore has nothing to break here: such a pair builds and passes plain-HTTP tests, while the path the clients take on CDP, HTTPS through the proxy, runs code those tests never reach.
- The `dependency-convergence` Maven Enforcer execution keeps it that way. Its `bannedDependencies` rule fails the build when any `org.apache.httpcomponents.client5` or `core5` artifact reaches the compile or runtime classpath, at whatever version, so a version set through a property is caught as well as a declared one. Its `dependencyConvergence` rule fails it when two paths in the tree ask for different versions of an AWS SDK, Spring Cloud AWS, Azure, reactor-netty, Jackson or BouncyCastle artifact that nothing manages.
- A change that needs a sync AWS client, such as S3, declares `apache5-client`, sets `Apache5HttpClient` on the client's builder, takes the HttpClient 5 versions from Spring Boot with no override, replaces the ban with a guard on that pair, and adds a test that calls the client over HTTPS through a proxy, as `SqsThroughCdpProxyIT` does for SQS.
- Tests build their own sync `SqsClient` to set up queues, through `FlociSqsClients`, which sets `UrlConnectionHttpClient` on the builder. `url-connection-client` is on the test classpath for them only.
- On CDP, `ProxyConfig` reads `HTTP_PROXY` once and `AwsConfig` sets it on the SQS client's Netty builder, which ignores the JVM proxy properties and the environment. `AzureServiceBusClientConfig` sets the same proxy on the Service Bus builder, on `127.0.0.1` when `HTTP_PROXY` names `localhost`: the CDP proxy listens on IPv4 loopback and `localhost` can resolve to `::1`. No JVM-wide proxy setting is changed. `SqsThroughCdpProxyIT` calls the application's SQS client over HTTPS to Floci through a Squid proxy, and checks Squid tunnelled the call, so a client built without the proxy fails it.
- `SqsThroughCdpProxyIT` trusts Floci's CA by setting the JVM trust-store properties while its class runs, and clears them after it, because the application's SQS client takes its trust from those properties. The JVM's default `SSLContext` is built once, from whatever trust store is set when something first asks for it. If that happens while Floci's store is set, every later test class in the same Failsafe fork that relies on the default `SSLContext` trusts only Floci. A test that needs public CAs and fails only after this class has run is that, not a flaky test.

## Service Bus transport

- `AzureServiceBusClientConfig` builds the sender by hand rather than through spring-cloud-azure autoconfiguration: SAS is the agreed authentication for PIMS, and keeping the client's construction in one place keeps it swappable, for example to Managed Identity.
- The proxy options name `ProxyAuthenticationType.NONE` explicitly. The CDP proxy asks for no credentials, and leaving the type unset sends the AMQP client down its system-default proxy path, which mishandles proxy challenges.
- On CDP the sender uses `AMQP_WEB_SOCKETS`, so it reaches the namespace on port 443 through the CDP proxy. The emulator cannot do websockets, so the stack and the integration tests that send messages use plain `AMQP` with no proxy.
- `ServiceBusThroughCdpProxyIT` builds the sender the application builds, with websockets and the proxy options taken from `HTTP_PROXY`, points it at a namespace through a Squid proxy, and checks Squid saw a `CONNECT` to the namespace on port 443. The namespace does not exist, so the send itself fails; the test proves only the path to the proxy, which is the part no other test takes.

## DLQ browsing

- A list samples the queue depth before receiving. Receiving hides messages, and `ApproximateNumberOfMessages` counts only visible ones, so a later reading would be short by the page just received.
- Every browsed message is made visible again straight away, so browsing never holds a message back from replay.
- SQS calls wait on `join()`, which wraps a failure in `CompletionException`. `GlobalExceptionHandler` unwraps it, so an SQS failure still returns 502 rather than 500.
- Replay-all leaves the destination unset, so SQS moves messages back to the source queue named in the DLQ's redrive-allow policy. CDP provisions the queues that way.
