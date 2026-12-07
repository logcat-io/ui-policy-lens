package lens.codegen

import org.flywaydb.core.Flyway
import org.jooq.codegen.GenerationTool
import org.jooq.meta.jaxb.Configuration
import org.jooq.meta.jaxb.Database
import org.jooq.meta.jaxb.Generate
import org.jooq.meta.jaxb.Generator
import org.jooq.meta.jaxb.Jdbc
import org.jooq.meta.jaxb.Target
import org.testcontainers.postgresql.PostgreSQLContainer
import java.io.File

fun main(args: Array<String>) {
    val (migrations, output) = args
    // 지난 생성물이 남으면 지워진 테이블이 계속 컴파일된다.
    File(output).deleteRecursively()
    PostgreSQLContainer("postgres:19-alpine").use { postgres ->
        postgres.start()
        Flyway.configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations("filesystem:$migrations")
            .load()
            .migrate()
        GenerationTool.generate(
            Configuration()
                .withJdbc(Jdbc().withUrl(postgres.jdbcUrl).withUser(postgres.username).withPassword(postgres.password))
                .withGenerator(
                    Generator()
                        .withName("org.jooq.codegen.KotlinGenerator")
                        .withDatabase(
                            Database()
                                .withName("org.jooq.meta.postgres.PostgresDatabase")
                                .withInputSchema("public")
                                .withExcludes("flyway_schema_history"),
                        )
                        .withGenerate(Generate().withPojos(false).withDaos(false))
                        .withTarget(Target().withPackageName("lens.infrastructure.jooq.generated").withDirectory(output)),
                ),
        )
    }
}
