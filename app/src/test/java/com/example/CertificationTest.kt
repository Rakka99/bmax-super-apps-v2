package com.example.certification

import com.example.data.repository.SupabaseRepository
import kotlinx.coroutines.runBlocking
import org.junit.Test

class CertificationTest {
    @Test
    fun testBillerCertification() {
        runBlocking {
            val repo = SupabaseRepository()
            val result = repo.fetchBillerLoginVerificationSummary()
            if (result.isSuccess) {
                val summary = result.getOrNull()
                println("=== BILLER CERTIFICATION SUMMARY ===")
                println(summary)
                println("=====================================")
            } else {
                println("FAILED TO FETCH CERTIFICATION")
                result.exceptionOrNull()?.printStackTrace()
            }
        }
    }
}
