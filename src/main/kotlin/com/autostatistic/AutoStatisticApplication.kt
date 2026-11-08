package com.autostatistic

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication

@SpringBootApplication
@ConfigurationPropertiesScan
class AutoStatisticApplication

fun main(args: Array<String>) {
    runApplication<AutoStatisticApplication>(*args)
}
