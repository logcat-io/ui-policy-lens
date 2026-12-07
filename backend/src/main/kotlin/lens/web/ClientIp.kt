package lens.web

import jakarta.servlet.http.HttpServletRequest
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.server.ResponseStatusException
import java.net.Inet4Address
import java.net.InetAddress

/** 신뢰 CIDR 하나. 너무 넓은 대역은 만들 수 없다. */
class Cidr private constructor(private val network: ByteArray, private val prefix: Int) {

    fun contains(address: InetAddress): Boolean {
        val bytes = address.address
        if (bytes.size != network.size) return false
        for (i in 0 until prefix / 8) if (bytes[i] != network[i]) return false
        val rest = prefix % 8
        if (rest == 0) return true
        val mask = (0xFF shl (8 - rest)) and 0xFF
        return (bytes[prefix / 8].toInt() and mask) == (network[prefix / 8].toInt() and mask)
    }

    companion object {
        private val FORBIDDEN = listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")

        fun parse(text: String): Cidr {
            val trimmed = text.trim()
            require(trimmed.count { it == '/' } == 1) { "invalid CIDR: $trimmed" }
            val (host, length) = trimmed.split('/')
            val address = IpLiteral.parse(host) ?: throw IllegalArgumentException("invalid CIDR address")
            val prefix = length.toIntOrNull() ?: throw IllegalArgumentException("invalid CIDR prefix")
            val bits = address.address.size * 8
            require(prefix in 1..bits) { "CIDR prefix out of range" }
            require(trimmed !in FORBIDDEN) { "broad private range is not a trust boundary" }
            // 신뢰 대역은 한 호스트나 좁은 부분망이어야 한다.
            require(prefix >= if (bits == 32) 16 else 64) { "CIDR too broad" }
            return Cidr(address.address, prefix)
        }
    }
}

/** DNS 조회 없이 IP 리터럴만 받는다. IPv4-mapped IPv6는 IPv4로 합친다. */
object IpLiteral {
    private val v4 = Regex("""^(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(\.(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3}$""")
    private val v6 = Regex("""^[0-9A-Fa-f:.]+$""")

    fun parse(text: String): InetAddress? {
        val candidate = text.trim()
        if (candidate.isEmpty() || candidate != text) return null
        val literal = v4.matches(candidate) || (candidate.contains(':') && v6.matches(candidate))
        if (!literal) return null
        return try {
            InetAddress.getByName(candidate)
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * 신뢰한 socket peer에서 온 공개 요청만 X-Real-IP를 쓴다. 그 밖에는 remoteAddr이다.
 * X-Forwarded-For·Forwarded는 어떤 경우에도 보지 않는다.
 */
@Component
class ClientIpResolver(@Value("\${lens.trusted-proxy-cidrs:}") cidrs: String) {

    private val trusted = cidrs.split(',').map(String::trim).filter(String::isNotEmpty).map(Cidr::parse)

    fun resolve(request: HttpServletRequest): String {
        val peer = IpLiteral.parse(request.remoteAddr) ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        if (trusted.none { it.contains(peer) }) return key(peer)
        val values = request.getHeaders("X-Real-IP").toList()
        if (values.size != 1) throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        val client = IpLiteral.parse(values.single()) ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        return key(client)
    }

    /** IPv4는 주소별, IPv6는 /64(한 가입자 대역)로 묶는다. 같은 /64의 /128을 바꿔도 key가 같다. */
    private fun key(address: InetAddress): String =
        if (address is Inet4Address) address.hostAddress
        else address.address.copyOf(8).joinToString(":", postfix = "::/64") { "%02x".format(it) }
}
