package info.zwyssig.massif.consensus;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import org.apache.ratis.grpc.GrpcTlsConfig;
import org.apache.ratis.protocol.RaftGroup;
import org.apache.ratis.statemachine.StateMachine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** #89: a product that forgets a setting is told so; it used to start with the values of another product. */
class RatisConfigRequiredSettingsTest {

    private static final String A_GROUP = UUID.randomUUID().toString();

    private final RatisConfig config = new RatisConfig();

    private static RatisProperties properties(String groupId, String storageDir) {
        return new RatisProperties(groupId, "n1", List.of("n1:127.0.0.1:9810"), storageDir, 0, 0, null);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  "})
    @DisplayName("without a group id no Raft group is built, and the message names the setting")
    void aMissingGroupIdIsRefused(String groupId) {
        // arrange
        RatisProperties props = properties(groupId, "unused");

        // act
        var refused = assertThrows(IllegalStateException.class, () -> config.raftGroup(props));

        // assert
        assertTrue(refused.getMessage().contains("groupId"), refused.getMessage());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  "})
    @DisplayName("without a storage directory no Raft server is built, and the message names the setting")
    void aMissingStorageDirectoryIsRefused(String storageDir) {
        // arrange
        RatisProperties props = properties(A_GROUP, storageDir);
        RaftGroup group = config.raftGroup(props);
        var beans = new StaticListableBeanFactory();
        beans.addBean("stateMachine", new CountingStateMachine());

        // act
        var refused = assertThrows(IllegalStateException.class, () -> config.raftServer(props, group,
                beans.getBeanProvider(StateMachine.class), beans.getBeanProvider(StateMachine.Registry.class),
                beans.getBeanProvider(GrpcTlsConfig.class), beans.getBeanProvider(RaftServerSettings.class)));

        // assert
        assertTrue(refused.getMessage().contains("storageDir"), refused.getMessage());
    }
}
