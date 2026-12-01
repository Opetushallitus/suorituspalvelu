package fi.oph.suorituspalvelu.security

import org.ietf.jgss.Oid
import org.junit.jupiter.api.Assertions.{assertEquals, assertNull}
import org.junit.jupiter.api.Test
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder

class AuditLogTest {
  @Test def returnsAuthenticatedCallerOid(): Unit =
    val oid = "1.2.246.562.24.21250967215"
    withAuthenticatedCaller(oid) {
      assertEquals(new Oid(oid), AuditLog.getCurrentPersonOid())
    }

  @Test def returnsNullForInvalidCallerOid(): Unit =
    withAuthenticatedCaller("kayttaja") {
      assertNull(AuditLog.getCurrentPersonOid())
    }

  private def withAuthenticatedCaller(username: String)(test: => Unit): Unit =
    val previousContext = SecurityContextHolder.getContext()
    val context = SecurityContextHolder.createEmptyContext()
    context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(username, null, java.util.List.of()))
    SecurityContextHolder.setContext(context)
    try
      test
    finally
      SecurityContextHolder.setContext(previousContext)
}
