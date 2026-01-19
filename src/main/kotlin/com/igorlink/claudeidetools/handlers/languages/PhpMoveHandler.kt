package com.igorlink.claudeidetools.handlers.languages

import com.igorlink.claudeidetools.model.RefactoringResponse
import com.igorlink.claudeidetools.util.PluginAvailability
import com.igorlink.claudeidetools.util.PsiReflectionUtils
import com.igorlink.claudeidetools.util.RefactoringExecutor
import com.igorlink.claudeidetools.util.RefactoringTimeouts
import com.igorlink.claudeidetools.util.SourceRootDetector
import com.igorlink.claudeidetools.util.SourceRootType
import com.igorlink.claudeidetools.util.SupportedLanguage
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement

/**
 * Handler for PHP move refactoring operations.
 *
 * Supports moving PHP classes to different namespaces. Uses PhpStorm's
 * move refactoring API via reflection to avoid compile-time dependency
 * on the PHP plugin.
 *
 * ## Supported Elements
 * - Classes
 * - Interfaces
 * - Traits
 * - Enums (PHP 8.1+)
 *
 * ## Target Format
 * The target namespace should be a fully qualified namespace, e.g.:
 * - `App\Services` - Move to Services namespace
 * - `App\Models\User` - Nested namespace
 *
 * ## Requirements
 * - PhpStorm or IntelliJ IDEA with PHP plugin installed
 * - PSR-4 autoloading must be configured in composer.json
 *
 * @see com.igorlink.claudeidetools.handlers.MoveHandler The main handler that routes to this language-specific handler
 * @see PluginAvailability Plugin detection utility
 */
object PhpMoveHandler {

    private const val PHP_CLASS = "com.jetbrains.php.lang.psi.elements.PhpClass"

    /**
     * Attempts to move a PHP class to a different namespace.
     *
     * Finds the enclosing PHP class for the given element and moves it
     * to the target namespace using PhpStorm's PhpMoveClassesProcessor.
     *
     * @param project The IntelliJ project context
     * @param element The PSI element at the target location (class or element within a class)
     * @param targetNamespace The fully qualified target namespace (e.g., "App\\Services")
     * @param searchInComments Whether to also update occurrences in comments
     * @param searchTextOccurrences Whether to also update text occurrences in strings
     * @return [RefactoringResponse] with success status and message
     */
    fun move(
        project: Project,
        element: PsiElement,
        targetNamespace: String,
        searchInComments: Boolean,
        @Suppress("UNUSED_PARAMETER") searchTextOccurrences: Boolean
    ): RefactoringResponse {
        val phpClass = ReadAction.compute<PsiElement?, Throwable> {
            PsiReflectionUtils.findParentOfType(element, PHP_CLASS, strict = false)
        }

        if (phpClass == null) {
            return RefactoringResponse(
                false,
                "No PHP class found at the specified location"
            )
        }

        // Determine source root type (main vs test)
        val sourceRootType = SourceRootDetector.determineSourceRootType(project, phpClass)

        if (sourceRootType == SourceRootType.NONE) {
            val className = ReadAction.compute<String, Throwable> {
                PsiReflectionUtils.getElementName(phpClass)
            }
            return RefactoringResponse(
                false,
                "Class '$className' is not in project source roots. " +
                "Only files in source roots can be moved."
            )
        }

        return performPhpMove(
            project,
            phpClass,
            targetNamespace,
            searchInComments
        )
    }

    /**
     * Performs the actual PHP class move using PhpStorm's refactoring API via reflection.
     */
    private fun performPhpMove(
        project: Project,
        phpClass: PsiElement,
        targetNamespace: String,
        searchInComments: Boolean
    ): RefactoringResponse {
        val className = ReadAction.compute<String, Throwable> {
            PsiReflectionUtils.getElementName(phpClass)
        }

        return RefactoringExecutor.executeOnEdtWithCallback(
            timeoutSeconds = RefactoringTimeouts.MOVE
        ) { callback ->
            try {
                // Use PhpMoveClassProcessor - it handles directory creation via PhpFileCreationInfo
                val error = runMoveProcessor(project, phpClass, targetNamespace, searchInComments)

                if (error == null) {
                    callback.success("Moved '$className' to namespace '$targetNamespace' in project '${project.name}'")
                } else {
                    callback.failure(error)
                }
            } catch (e: Exception) {
                callback.failure("Move refactoring failed: ${e.message}")
            }
        }
    }

    /**
     * Runs the PHP move processor via reflection using PhpMoveClassProcessor.
     * Returns error message on failure, null on success.
     */
    private fun runMoveProcessor(
        project: Project,
        phpClass: PsiElement,
        targetNamespace: String,
        searchInComments: Boolean
    ): String? {
        try {
            val className = PsiReflectionUtils.getElementName(phpClass)
            if (className == "unknown") {
                return "Could not get class name"
            }
            val fileName = "$className.php"

            // Get the target directory path using PhpDirectoryByPsrProvider
            val contextDir = phpClass.containingFile?.virtualFile?.parent
                ?: return "Could not get containing directory"

            val providerClass = Class.forName("com.jetbrains.php.roots.PhpDirectoryByPsrProvider")
            val getDefaultProviderMethod = providerClass.getMethod("getDefaultProvider")
            val provider = getDefaultProviderMethod.invoke(null)

            val virtualFileClass = Class.forName("com.intellij.openapi.vfs.VirtualFile")
            val suggestDirectoriesMethod = providerClass.getMethod(
                "suggestDirectories",
                Project::class.java,
                virtualFileClass,
                String::class.java
            )

            @Suppress("UNCHECKED_CAST")
            val directories = suggestDirectoriesMethod.invoke(provider, project, contextDir, targetNamespace) as? List<String>

            if (directories.isNullOrEmpty()) {
                return "Could not find directory for namespace '$targetNamespace'. Make sure PSR-4 autoloading is configured in composer.json"
            }

            val targetPath = directories.first()

            // Create PhpFileCreationInfo using generateConfiguration
            val fileCreationInfoClass = Class.forName("com.jetbrains.php.refactoring.PhpFileCreationInfo")
            val generateConfigMethod = fileCreationInfoClass.getMethod(
                "generateConfiguration",
                Project::class.java,
                String::class.java,
                String::class.java,
                Boolean::class.javaPrimitiveType
            )
            val fileCreationInfo = try {
                generateConfigMethod.invoke(null, project, targetPath, fileName, false)
            } catch (e: java.lang.reflect.InvocationTargetException) {
                return "PhpFileCreationInfo failed: ${e.targetException?.message ?: e.message}"
            } ?: return "PhpFileCreationInfo.generateConfiguration returned null"

            // Create PhpMoveClassSettings with PhpFileCreationInfo
            val settingsClass = Class.forName("com.jetbrains.php.refactoring.move.clazz.PhpMoveClassSettings")
            val phpClassClass = Class.forName(PHP_CLASS)

            val settingsConstructor = settingsClass.getConstructor(
                phpClassClass,
                String::class.java,
                fileCreationInfoClass,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType
            )
            val settings = settingsConstructor.newInstance(
                phpClass,
                targetNamespace,
                fileCreationInfo,
                false,  // isScopeContainsMultipleClasses
                false   // extractClass
            )

            // Create PhpMoveClassProcessor
            val processorClass = Class.forName("com.jetbrains.php.refactoring.move.clazz.PhpMoveClassProcessor")
            val processorConstructor = processorClass.getConstructor(
                Project::class.java,
                settingsClass,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType
            )
            val processor = processorConstructor.newInstance(
                project,
                settings,
                searchInComments,
                false  // searchForTextOccurrences
            )

            // Call setPreviewUsages(false)
            try {
                val setPreviewMethod = processorClass.getMethod("setPreviewUsages", Boolean::class.javaPrimitiveType)
                setPreviewMethod.invoke(processor, false)
            } catch (e: Exception) {
                // Method might not exist
            }

            // Call run()
            val runMethod = processorClass.getMethod("run")
            runMethod.invoke(processor)

            return null // success
        } catch (e: java.lang.reflect.InvocationTargetException) {
            return "Refactoring failed: ${e.targetException?.message ?: e.message}"
        } catch (e: Exception) {
            return "Refactoring failed: ${e.message}"
        }
    }

    /**
     * Checks if the PHP plugin is available in the current IDE.
     *
     * @return `true` if PHP plugin is available, `false` otherwise
     */
    fun isAvailable(): Boolean = PluginAvailability.isAvailable(SupportedLanguage.PHP)
}
