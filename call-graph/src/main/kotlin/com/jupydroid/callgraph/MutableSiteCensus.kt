package com.jupydroid.callgraph

import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * The census of shared mutable state — the survey's first half. A declaration is a site when it
 * can be written from more than one place: a member or top-level `var`, a `val` whose declared
 * type or initializer names a mutable container, or a local that escapes into a lambda. The kinds
 * are pinned as fixture Kotlin in `cases/MutableSites.kt`; `SiteClassifier` owns what kind a
 * declaration is, `LocalCapture` owns whether a local escapes, `SourceLocations` owns what a site
 * is called.
 *
 * ```
 * MutableSiteCensus(session).sites().forEach { println("${it.kind} ${it.name} ${it.path}:${it.line}") }
 * ```
 */
class MutableSiteCensus(private val session: CallGraphSession) {
  private val classifier = SiteClassifier()
  private val captures = LocalCapture(session)
  private val computed by lazy { compute() }

  /** Every site in the session's sources, in file order: files sorted by path, declarations in document order. */
  fun sites(): List<MutableSite> = computed

  private fun compute(): List<MutableSite> {
    val ktFiles = session.ktFiles
    val files = ktFiles.sortedBy { file -> SourceLocations.pathOf(file) }
    return files.flatMap { file -> sitesIn(file) }
  }

  private fun sitesIn(file: KtFile): List<MutableSite> {
    val declarations = file.collectDescendantsOfType<KtElement> { element -> isSiteDeclaration(element) }
    return declarations.mapNotNull { element -> siteOf(element) }
  }

  private fun isSiteDeclaration(element: KtElement): Boolean =
    element is KtProperty || (element is KtParameter && element.hasValOrVar())

  /** The site [element] declares, or `null` — the same predicate the census applies, for the accessor pass. */
  fun siteOf(element: KtElement): MutableSite? = (element as? KtProperty)?.let { property -> propertySite(property) }
    ?: (element as? KtParameter)?.let { parameter -> parameterSite(parameter) }

  private fun propertySite(property: KtProperty): MutableSite? {
    if (property.isLocal) return localSite(property)
    val kind = classifier.kindOf(property)
    return kind?.let { site(property, it) }
  }

  private fun localSite(property: KtProperty): MutableSite? {
    if (!captures.escapes(property)) return null
    val kind = classifier.localKindOf(property)
    return kind?.let { site(property, it, captured = true) }
  }

  private fun parameterSite(parameter: KtParameter): MutableSite? {
    val kind = classifier.kindOf(parameter) ?: return null
    return MutableSite(
      kind,
      SourceLocations.siteName(parameter),
      SourceLocations.pathOf(parameter),
      SourceLocations.lineOf(parameter),
    )
  }

  private fun site(property: KtProperty, kind: MutableSiteKind, captured: Boolean = false): MutableSite = MutableSite(
    kind,
    SourceLocations.siteName(property),
    SourceLocations.pathOf(property),
    SourceLocations.lineOf(property),
    captured = captured,
    volatile = classifier.isVolatile(property),
  )
}
