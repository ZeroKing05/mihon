package mihon.feature.sync

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

class SocketCancellationTest {

    @Test
    fun `cancelling closes a socket blocked in a read`(): Unit = runBlocking(Dispatchers.IO) {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                server.accept().use {
                    val reader = launch {
                        socket.closingOnCancel { socket.inputStream.read() }
                    }
                    delay(200)

                    withTimeout(5_000) {
                        reader.cancel()
                        reader.join()
                    }
                    socket.isClosed shouldBe true
                }
            }
        }
    }
}
