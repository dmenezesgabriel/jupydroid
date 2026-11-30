package com.jupydroid.callgraph

/** One read or write of a [site]: the walk node it belongs to, whether it assigns, where it is. */
data class SiteAccess(val site: MutableSite, val write: Boolean, val node: String, val path: String, val line: Int)

/** A site-named reference the front end could not resolve — recorded, never silently dropped. */
data class UnresolvedReference(val name: String, val path: String, val line: Int)

/** What the accessor pass found: the resolved accesses and the site-named references left unresolved. */
data class AccessResult(val accesses: List<SiteAccess>, val unresolved: List<UnresolvedReference>)
