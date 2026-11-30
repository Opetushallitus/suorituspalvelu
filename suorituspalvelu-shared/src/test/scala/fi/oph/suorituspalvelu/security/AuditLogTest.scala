package fi.oph.suorituspalvelu.security

import org.ietf.jgss.Oid
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder

class AuditLogTest {
  @Test def returnsAuthenticatedCallerOid(): Unit =
    val oid = "1.2.246.562.24.21250967215"
    val previousContext = SecurityContextHolder.getContext()
    val context = SecurityContextHolder.createEmptyContext()
    context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(oid, null, java.util.List.of()))
    SecurityContextHolder.setContext(context)
    try
      assertEquals(new Oid(oid), AuditLog.getCurrentPersonOid())
    finally
      SecurityContextHolder.setContext(previousContext)
}
