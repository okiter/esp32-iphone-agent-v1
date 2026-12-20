package ai.manina.agent.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmClientCleartextTest {
    @Test
    fun `allows https for any host`() {
        assertTrue(LlmClient.isCleartextAllowed("https://api.openai.com/v1/chat/completions"))
        assertTrue(LlmClient.isCleartextAllowed("https://192.168.31.26:8000/v1"))
    }

    @Test
    fun `allows http for localhost and mdns`() {
        assertTrue(LlmClient.isCleartextAllowed("http://localhost:8000/v1"))
        assertTrue(LlmClient.isCleartextAllowed("http://127.0.0.1:11434/v1"))
        assertTrue(LlmClient.isCleartextAllowed("http://[::1]:8000/v1"))
        assertTrue(LlmClient.isCleartextAllowed("http://macbook.local:8000/v1"))
    }

    @Test
    fun `allows http for private LAN and tailscale ranges`() {
        assertTrue(LlmClient.isCleartextAllowed("http://192.168.31.26:8000/v1"))
        assertTrue(LlmClient.isCleartextAllowed("http://10.0.0.5:8000/v1"))
        assertTrue(LlmClient.isCleartextAllowed("http://172.16.0.10:8000/v1"))
        assertTrue(LlmClient.isCleartextAllowed("http://172.31.255.1:8000/v1"))
        assertTrue(LlmClient.isCleartextAllowed("http://100.64.0.1:8000/v1"))
        assertTrue(LlmClient.isCleartextAllowed("http://100.127.255.254:8000/v1"))
    }

    @Test
    fun `rejects http for public hosts and out-of-range ips`() {
        assertFalse(LlmClient.isCleartextAllowed("http://api.openai.com/v1"))
        assertFalse(LlmClient.isCleartextAllowed("http://8.8.8.8:8000/v1"))
        assertFalse(LlmClient.isCleartextAllowed("http://172.15.0.1:8000/v1"))
        assertFalse(LlmClient.isCleartextAllowed("http://172.32.0.1:8000/v1"))
        assertFalse(LlmClient.isCleartextAllowed("http://100.63.255.255:8000/v1"))
        assertFalse(LlmClient.isCleartextAllowed("http://100.128.0.1:8000/v1"))
    }
}
