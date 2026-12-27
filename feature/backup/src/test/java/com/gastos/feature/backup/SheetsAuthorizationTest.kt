package com.gastos.feature.backup

import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.api.client.testing.http.MockHttpTransport
import com.google.api.client.testing.http.MockLowLevelHttpResponse
import com.google.api.services.drive.DriveScopes
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetsAuthorizationTest {
    private fun grant(scopes: List<String> = driveScopes, token: String? = "synthetic") =
        mockk<AuthorizationResult> {
            every { hasResolution() } returns false
            every { grantedScopes } returns scopes
            every { accessToken } returns token
        }

    private fun transport(verified: Boolean) = MockHttpTransport.Builder()
        .setLowLevelHttpResponse(
            MockLowLevelHttpResponse()
                .setContentType("application/json")
                .setContent("""{"sub":"google-1","email":"one@example.test","email_verified":$verified,"name":"Demo"}""")
        ).build()

    @Test
    fun `authorization uses the identity of the grant and the existing workbook key`() = runTest {
        val transport = transport(true)
        val account = grant().driveAccount(transport)
        assertEquals(DriveAccount("google-1", "one@example.test"), account)
        assertEquals("spreadsheet_id_account_google-1", SheetsLinkStore.getAccountPreferenceKey(account.id, account.email))
        assertEquals("https://www.googleapis.com/oauth2/v3/userinfo", transport.lowLevelHttpRequest.url)
        assertEquals("Bearer synthetic", transport.lowLevelHttpRequest.getFirstHeaderValue("Authorization"))
    }

    @Test
    fun `partial grants and missing tokens stop before the identity request`() = runTest {
        val transport = transport(true)
        for (result in listOf(
            grant(listOf(DriveScopes.DRIVE_FILE)),
            grant(listOf(DriveScopes.DRIVE_APPDATA)),
            grant(token = null)
        )) {
            assertTrue(runCatching { result.driveAccount(transport) }.exceptionOrNull() is IllegalStateException)
        }
        assertNull(transport.lowLevelHttpRequest)
    }

    @Test
    fun `unverified email cannot become the selected account`() = runTest {
        assertTrue(runCatching { grant().driveAccount(transport(false)) }.exceptionOrNull() is IllegalStateException)
    }
}
