package com.igorlink.claudeidetools.handlers.languages

import com.igorlink.claudeidetools.model.ExtractMethodRequest
import com.igorlink.claudeidetools.model.RefactoringResponse
import com.igorlink.claudeidetools.util.PluginAvailability
import com.igorlink.claudeidetools.util.PsiReflectionUtils
import com.igorlink.claudeidetools.util.RefactoringExecutor
import com.igorlink.claudeidetools.util.SupportedLanguage
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile

/**
 * Handler for PHP extract method refactoring operations.
 *
 * Supports extracting code blocks into new PHP methods. Uses reflection
 * to access PHP plugin APIs to avoid compile-time dependency.
 *
 * ## Method Types
 * - Regular methods
 * - Static methods
 * - Private/protected/public methods
 *
 * ## PHP-Specific Considerations
 * - Proper visibility modifiers
 * - Type hints for parameters and return types
 * - Static context handling
 *
 * ## Current Limitations
 * Full PHP extract method requires PhpStorm or IDEA with PHP plugin.
 * Currently, this handler cannot perform the extraction programmatically.
 * Users should use the IDE UI for extractions.
 *
 * @see com.igorlink.claudeidetools.handlers.ExtractMethodHandler The main handler that routes to this language-specific handler
 * @see PsiReflectionUtils Reflection utilities for file type validation
 * @see PluginAvailability Plugin detection utility
 */
object PhpExtractMethodHandler {

    /** PHP file PSI class for file type validation. */
    private const val PHP_FILE_CLASS = "com.jetbrains.php.lang.psi.PhpFile"

    /**
     * Entry point for extracting code from a PHP file.
     *
     * Validates that the file is a valid PHP file before delegating
     * to the actual extraction logic.
     *
     * @param project The IntelliJ project context
     * @param psiFile The file containing the code to extract
     * @param request The extraction request with range and method name
     * @return [RefactoringResponse] with success status and message
     */
    fun extractFromFile(
        project: Project,
        psiFile: PsiFile,
        request: ExtractMethodRequest
    ): RefactoringResponse {
        if (!PsiReflectionUtils.isFileOfType(psiFile, PHP_FILE_CLASS)) {
            return RefactoringResponse(false, "File is not a valid PHP file")
        }
        return extract(project, psiFile, request)
    }

    /**
     * Attempts to extract a code block into a new PHP method.
     *
     * Currently cannot perform the extraction due to PHP plugin API requirements.
     * Returns an informative error message with the extraction details.
     *
     * @param project The IntelliJ project context
     * @param phpFile The PHP file containing the code
     * @param request The extraction request with positions and method name
     * @return [RefactoringResponse] with failure status and informative message
     */
    private fun extract(
        project: Project,
        phpFile: PsiFile,
        request: ExtractMethodRequest
    ): RefactoringResponse {
        return RefactoringExecutor.executeWithCallback(
            project = project,
            commandName = "MCP Extract PHP Method: ${request.methodName}"
        ) { callback ->
            // PHP extract method requires PhpStorm or IDEA with PHP plugin
            callback.failure(
                "PHP extract method requires PhpStorm or IDEA with PHP plugin. " +
                "Use the IDE UI for extracting PHP methods. " +
                "Method name: ${request.methodName}, " +
                "range: ${request.startLine}:${request.startColumn} - ${request.endLine}:${request.endColumn}"
            )
        }
    }

    /**
     * Checks if the PHP plugin is available in the current IDE.
     *
     * Delegates to [PluginAvailability] for centralized, cached plugin detection.
     *
     * @return `true` if PHP plugin is available, `false` otherwise
     */
    fun isAvailable(): Boolean = PluginAvailability.isAvailable(SupportedLanguage.PHP)
}
