package com.hindsight.store

/**
 * Schema v1 DDL. Source of truth is `/resources/sql/schema.v1.sql`;
 * this loads it at class-init so callers only need `Schema.ddl`.
 */
object Schema {
    const val VERSION: Int = 1
    const val DDL_RESOURCE: String = "/sql/schema.v1.sql"

    val ddl: String by lazy {
        Schema::class.java.getResourceAsStream(DDL_RESOURCE)
            ?.bufferedReader(Charsets.UTF_8)
            ?.use { it.readText() }
            ?: error("Schema resource $DDL_RESOURCE not found on the classpath.")
    }
}
