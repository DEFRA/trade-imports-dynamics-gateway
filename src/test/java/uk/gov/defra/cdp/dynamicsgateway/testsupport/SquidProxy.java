package uk.gov.defra.cdp.dynamicsgateway.testsupport;

import java.io.IOException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

public final class SquidProxy {

    private static final int PORT = 3128;
    private static final String ACCESS_LOG = "/var/log/squid/access.log";

    private SquidProxy() {
    }

    @SuppressWarnings("resource")
    public static GenericContainer<?> container() {
        return new GenericContainer<>(ContainerImages.named("squid"))
            .withExposedPorts(PORT)
            .withCopyToContainer(Transferable.of("""
                http_port %d
                http_access allow all
                cache deny all
                access_log stdio:%s
                """.formatted(PORT, ACCESS_LOG)), "/etc/squid/squid.conf")
            .waitingFor(Wait.forLogMessage(".*Accepting HTTP Socket connections.*", 1));
    }

    public static String url(GenericContainer<?> squid) {
        return "http://%s:%d".formatted(squid.getHost(), squid.getMappedPort(PORT));
    }

    public static String accessLog(GenericContainer<?> squid) throws IOException, InterruptedException {
        return squid.execInContainer("cat", ACCESS_LOG).getStdout();
    }
}
