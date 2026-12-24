// Root coordinator for the GTNH Flow multi-module workspace.
// Concrete module build logic lives inside each module's own build.gradle.kts
// to enforce strict physical isolation (specs/platform-core.md §6).

tasks.register("verifyModuleBoundaries") {
    group = "verification"
    description = "Verifies physical Gradle module dependency isolation, pure-Java purity, compileOnly containment, bundle consistency, and cycle-freedom (B01/B02)."

    val gtnhflowEnableCraftingPlugin = providers.gradleProperty("gtnhflowEnableCraftingPlugin").get().toBoolean()
    val storageEnabled = providers.gradleProperty("gtnhflowEnableStoragePlugin").get().toBoolean()

    val expectedProjectDeps: Map<String, Set<String>> = mapOf(
        ":platform-api-public" to emptySet(),
        ":platform-api-internal" to setOf(":platform-api-public"),
        ":platform-runtime" to setOf(":platform-api-public", ":platform-api-internal"),
        ":platform-perception" to setOf(":platform-api-public", ":platform-api-internal"),
        ":platform-motor" to setOf(":platform-api-public", ":platform-api-internal"),
        ":platform-diagnostics" to setOf(":platform-api-public"),
        ":platform-ui" to setOf(":platform-api-public"),
        ":platform-mixins" to setOf(":platform-api-public", ":platform-api-internal"),
        ":feature-crafting" to setOf(":platform-api-public"),
        ":feature-storage" to setOf(":platform-api-public"),
    )

    val expectedBootstrapDeps: Set<String> = buildSet {
        add(":platform-api-public")
        add(":platform-api-internal")
        add(":platform-runtime")
        add(":platform-perception")
        add(":platform-motor")
        add(":platform-diagnostics")
        add(":platform-ui")
        add(":platform-mixins")
        if (gtnhflowEnableCraftingPlugin) {
            add(":feature-crafting")
        }
        if (storageEnabled) add(":feature-storage")
    }

    val projectDepConfigs = setOf(
        "api",
        "implementation",
        "compileOnly",
        "compileOnlyApi",
        "runtimeOnly",
        "annotationProcessor",
        "bundleModules",
    )

    val pureZeroExternalModules = setOf(
        ":feature-storage",
        ":platform-api-public",
        ":platform-api-internal",
        ":platform-runtime",
    )

    val gameTouchingModules = setOf(
        ":platform-perception",
        ":platform-motor",
        ":platform-mixins",
        ":platform-ui",
        ":feature-crafting",
    )

    val actualProjectDeps: Map<String, Set<String>> = subprojects.associate { sub ->
        val deps = sub.configurations
            .filter { it.name in projectDepConfigs }
            .flatMap { it.dependencies.withType(ProjectDependency::class.java) }
            .map { it.path }
            .toSet()
        sub.path to deps
    }

    val bootstrapBundleDeps: Set<String> = project(":app-bootstrap").configurations
        .findByName("bundleModules")
        ?.dependencies
        ?.withType(ProjectDependency::class.java)
        ?.map { it.path }
        ?.toSet()
        ?: emptySet()

    val pureZeroExternalActual: Map<String, Set<String>> = pureZeroExternalModules.associateWith { path ->
        project(path).configurations
            .filter { it.name in projectDepConfigs }
            .flatMap { cfg ->
                cfg.dependencies.filterNot { it is ProjectDependency }.map { dep ->
                    "${cfg.name}:${dep.group ?: "file"}:${dep.name}"
                }
            }
            .toSet()
    }

    val diagnosticsExternalActual: Set<String> = project(":platform-diagnostics").configurations
        .filter { it.name in projectDepConfigs }
        .flatMap { cfg ->
            cfg.dependencies.filterNot { it is ProjectDependency }.map { dep ->
                "${cfg.name}:${dep.group ?: "file"}:${dep.name}"
            }
        }
        .toSet()

    val gameModuleNonCompileOnlyExternal: Map<String, Set<String>> = gameTouchingModules.associateWith { path ->
        val allowedExternalConfigs = if (path == ":platform-mixins") {
            setOf("compileOnly", "annotationProcessor")
        } else {
            setOf("compileOnly")
        }
        project(path).configurations
            .filter { it.name in projectDepConfigs && it.name !in allowedExternalConfigs }
            .flatMap { cfg ->
                cfg.dependencies.filterNot { it is ProjectDependency }.map { dep ->
                    "${cfg.name}:${dep.group ?: "file"}:${dep.name}"
                }
            }
            .toSet()
    }

    val gameModuleCompileOnlyPresent: Map<String, Boolean> = gameTouchingModules.associateWith { path ->
        project(path).configurations
            .findByName("compileOnly")
            ?.dependencies
            ?.any { it !is ProjectDependency }
            ?: false
    }

    doLast {
        expectedProjectDeps.forEach { (modulePath, allowed) ->
            val actual = actualProjectDeps[modulePath]
                ?: throw GradleException("Missing expected subproject: $modulePath")
            if (actual != allowed) {
                throw GradleException(
                    "Physical Gradle dependency violation in $modulePath: expected=$allowed, actual=$actual",
                )
            }
        }

        val actualBootstrap = actualProjectDeps[":app-bootstrap"]
            ?: throw GradleException("Missing expected subproject: :app-bootstrap")
        if (actualBootstrap != expectedBootstrapDeps) {
            throw GradleException(
                "Bootstrap assembly dependency mismatch (gtnhflowEnableCraftingPlugin=$gtnhflowEnableCraftingPlugin): expected=$expectedBootstrapDeps, actual=$actualBootstrap",
            )
        }
        if (bootstrapBundleDeps != expectedBootstrapDeps) {
            throw GradleException(
                "Bootstrap bundleModules mismatch (gtnhflowEnableCraftingPlugin=$gtnhflowEnableCraftingPlugin): expected=$expectedBootstrapDeps, actual=$bootstrapBundleDeps",
            )
        }

        pureZeroExternalActual.forEach { (modulePath, extDeps) ->
            if (extDeps.isNotEmpty()) {
                throw GradleException(
                    "Pure-Java purity violation in $modulePath: external/MC main dependencies are forbidden, found=$extDeps",
                )
            }
        }

        val allowedDiagnosticsExternals = setOf("implementation:com.google.code.gson:gson")
        if (diagnosticsExternalActual != allowedDiagnosticsExternals) {
            throw GradleException(
                "Pure-Java purity violation in :platform-diagnostics: expected=$allowedDiagnosticsExternals, actual=$diagnosticsExternalActual",
            )
        }

        gameModuleNonCompileOnlyExternal.forEach { (modulePath, leakingExternals) ->
            if (leakingExternals.isNotEmpty()) {
                throw GradleException(
                    "compileOnly containment violation in $modulePath: external/MC deps must stay in compileOnly (and annotationProcessor for :platform-mixins), found=$leakingExternals",
                )
            }
        }

        gameModuleCompileOnlyPresent.forEach { (modulePath, hasCompileOnly) ->
            if (!hasCompileOnly) {
                throw GradleException(
                    "Expected MC 1.7.10 / Forge compileOnly classpath to be configured on $modulePath",
                )
            }
        }

        // Cycle check over the entire subproject DAG
        val visiting = mutableSetOf<String>()
        val visited = mutableSetOf<String>()
        fun dfs(node: String, trail: List<String>) {
            if (!visiting.add(node)) {
                throw GradleException("Dependency cycle detected: ${(trail + node).joinToString(" -> ")}")
            }
            for (next in actualProjectDeps[node].orEmpty()) {
                if (next !in visited) {
                    dfs(next, trail + node)
                }
            }
            visiting.remove(node)
            visited.add(node)
        }
        actualProjectDeps.keys.forEach { node ->
            if (node !in visited) {
                dfs(node, emptyList())
            }
        }

        logger.lifecycle(
            "Verified physical Gradle boundaries for {} modules (gtnhflowEnableCraftingPlugin={}) with zero cycles and strict pure-Java/compileOnly isolation.",
            actualProjectDeps.size,
            gtnhflowEnableCraftingPlugin,
        )
    }
}
