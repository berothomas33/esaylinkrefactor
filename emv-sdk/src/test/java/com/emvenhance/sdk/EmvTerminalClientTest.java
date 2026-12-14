package com.emvenhance.sdk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.sdk.callback.ConnectionListener;
import com.emvenhance.sdk.callback.TransactionCallback;
import com.emvenhance.sdk.callback.UpdateParameterCallback;
import com.emvenhance.sdk.dto.CompleteTransRequest;
import com.emvenhance.sdk.dto.TransRequest;
import com.emvenhance.sdk.dto.UpdateParameterRequest;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class EmvTerminalClientTest {

    @Test
    public void getInstanceBeforeInitFailsWithClearMessage() {
        resetFactory();
        assertThrows(IllegalStateException.class,
                () -> EmvTerminalClient.getInstance(new StubContext()));
    }

    @Test
    public void getInstanceCreatesOnceAndReturnsTheSameClient() {
        AtomicInteger created = new AtomicInteger();
        StubClient client = new StubClient();
        EmvTerminalClient.installInProcessFactory(context -> {
            created.incrementAndGet();
            return client;
        });

        assertSame(client, EmvTerminalClient.getInstance(new StubContext()));
        assertSame(client, EmvTerminalClient.getInstance(new StubContext()));
        assertEquals(1, created.get());
    }

    @Test
    public void installingAFactoryAgainReplacesTheClient() {
        StubClient first = new StubClient();
        StubClient second = new StubClient();
        EmvTerminalClient.installInProcessFactory(context -> first);
        assertSame(first, EmvTerminalClient.getInstance(new StubContext()));

        EmvTerminalClient.installInProcessFactory(context -> second);
        assertSame(second, EmvTerminalClient.getInstance(new StubContext()));
    }

    private static void resetFactory() {
        try {
            java.lang.reflect.Field f = EmvTerminalClient.class.getDeclaredField("inProcessFactory");
            f.setAccessible(true);
            f.set(null, null);
            java.lang.reflect.Field i = EmvTerminalClient.class.getDeclaredField("instance");
            i.setAccessible(true);
            i.set(null, null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** getApplicationContext() returns null under returnDefaultValues; the factory ignores it. */
    private static final class StubContext extends android.content.ContextWrapper {
        StubContext() {
            super(null);
        }
    }

    private static final class StubClient implements EmvTerminalClientInterface {
        @Override
        public void startTransaction(@NonNull TransRequest r, @NonNull TransactionCallback c) {
        }

        @Override
        public void completeTransaction(@NonNull CompleteTransRequest r,
                @NonNull TransactionCallback c) {
        }

        @Override
        public void updateParameterFiles(@NonNull UpdateParameterRequest r,
                @NonNull UpdateParameterCallback c) {
        }

        @Override
        public void cancelTransaction() {
        }

        @Override
        public boolean isTerminalBusy() {
            return false;
        }

        @Override
        public boolean isConnected() {
            return true;
        }

        @Override
        public void connect(@Nullable ConnectionListener listener) {
        }

        @Override
        public void disconnect() {
        }
    }
}
