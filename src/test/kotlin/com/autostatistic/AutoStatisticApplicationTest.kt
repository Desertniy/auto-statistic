package com.autostatistic

import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.collections.shouldNotBeEmpty
import org.flywaydb.core.Flyway
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationContext
import javax.sql.DataSource

@SpringBootTest
@ApplyExtension(SpringExtension::class)
class AutoStatisticApplicationTest(
    context: ApplicationContext,
) : FunSpec({
        test("context loads with DataSource and Flyway migrations applied") {
            context.getBeanNamesForType(DataSource::class.java).shouldNotBeEmpty()
            context
                .getBean(Flyway::class.java)
                .info()
                .applied()
                .toList()
                .shouldNotBeEmpty()
        }
    })
