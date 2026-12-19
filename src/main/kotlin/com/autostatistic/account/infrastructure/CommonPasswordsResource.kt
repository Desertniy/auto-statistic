package com.autostatistic.account.infrastructure

import com.autostatistic.account.domain.CommonPasswords
import com.autostatistic.account.domain.RawPassword
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Component
import java.util.Locale

@Component
class CommonPasswordsResource : CommonPasswords {
    private val entries =
        ClassPathResource("security/common-passwords.txt")
            .inputStream
            .bufferedReader(Charsets.UTF_8)
            .useLines { lines ->
                lines
                    .filterNot { it.isBlank() || it.startsWith('#') }
                    .map { it.lowercase(Locale.ROOT) }
                    .toSet()
            }

    override fun contains(candidate: RawPassword): Boolean = candidate.value.lowercase(Locale.ROOT) in entries
}
