package info.zwyssig.massif.consensus;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.ratis.client.RaftClient;
import org.apache.ratis.grpc.GrpcTlsConfig;
import org.apache.ratis.protocol.Message;
import org.apache.ratis.protocol.RaftClientReply;
import org.apache.ratis.protocol.RaftGroup;
import org.apache.ratis.protocol.RaftGroupId;
import org.apache.ratis.protocol.RaftPeer;
import org.apache.ratis.server.RaftServer;
import org.apache.ratis.statemachine.impl.BaseStateMachine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** suone#2488: a node whose partner is away retried its write up to 221 times a second, each try with log lines. */
class RatisConfigClientRetryTest {

    @TempDir
    Path storage;

    private static RaftPeer peer(String id) throws Exception {
        try (ServerSocket s = new ServerSocket(0)) {
            return RatisTestServers.peer(id, s.getLocalPort());
        }
    }

    private RaftServer start(RaftPeer self, RaftGroup group) throws Exception {
        RaftServer server = RaftServer.newBuilder().setServerId(self.getId()).setGroup(group)
                .setProperties(RatisTestServers.properties(self, storage.resolve(self.getId().toString())))
                .setStateMachine(new BaseStateMachine()).build();
        server.start();
        return server;
    }

    @Test
    @DisplayName("without a leader the client tries again a few times a second at most, and its write is taken soon after there is one")
    void theClientWaitsBetweenTwoTries() throws Exception {
        // arrange: one of two voters runs, so nobody leads; the server logs every refused try
        RaftPeer here = peer("here");
        RaftPeer away = peer("away");
        RaftGroup group = RaftGroup.valueOf(RaftGroupId.randomId(), here, away);
        ListAppender<ILoggingEvent> refused = new ListAppender<>();
        refused.start();
        Logger log = (Logger) LoggerFactory.getLogger("org.apache.ratis.grpc.server.GrpcClientProtocolService");
        log.addAppender(refused);
        var noTls = new StaticListableBeanFactory().getBeanProvider(GrpcTlsConfig.class);
        try (RaftServer first = start(here, group); RaftClient client = new RatisConfig().raftClient(group, noTls)) {

            // act
            CompletableFuture<RaftClientReply> write = CompletableFuture.supplyAsync(() -> {
                try {
                    return client.io().send(Message.valueOf("waiting"));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            Thread.sleep(5_000);

            // assert
            int tries = List.copyOf(refused.list).size();
            assertFalse(write.isDone(), "nobody leads, so the write waits");
            assertTrue(tries > 0 && tries <= 25, tries + " tries in 5 s");

            // act + assert: the partner is back
            try (RaftServer second = start(away, group)) {
                assertTrue(write.get(10, TimeUnit.SECONDS).isSuccess());
            }
        } finally {
            log.detachAppender(refused);
        }
    }
}
