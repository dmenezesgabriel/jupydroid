package com.jupydroid.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import dev.detekt.api.config
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import java.net.URI

/**
 * One finding per declared name — every `KtNamedDeclaration` the PSI dispatches: class or object
 * (enum entry included), function, property, value or catch parameter, type parameter, type alias
 * and destructuring entry; a constructor inherits its class's name and writes none of its own.
 * The finding lands when any of the name's camelCase or snake_case tokens is in the
 * `abbreviations` dictionary. The dictionary is the whole contract: idiomatic letters (`it`, `e`,
 * `i`, `x`, …) are carve-outs by never being listed. The Working Agreement's naming rule
 * (AGENTS.md, code style) as a predicate detekt can count; the counted and uncounted cases are
 * pinned in `detekt-rules/src/test/resources/cases/AbbreviatedNames.kt`.
 */
class NoAbbreviatedNames(config: Config) :
  Rule(
    config,
    "Spell the name out — the few keystrokes are cheaper than a reader guessing the shorthand.",
    URI.create("https://github.com/dmenezesgabriel/jupydroid/blob/main/AGENTS.md"),
  ) {
  private val abbreviations: List<String> by config(defaultValue = emptyList())
  private val dictionary = abbreviations.map { it.lowercase() }.toSet()

  // Every named declaration — class, object, function, property, parameter, type parameter, type
  // alias, destructuring entry — is routed through this one dispatch by the Kotlin PSI, so the
  // rule states "declared name" once instead of listing the kinds it happens to know. A
  // constructor reaches it too, inheriting its class's name without declaring one: only a
  // declaration with a name identifier of its own is checked.
  override fun visitNamedDeclaration(declaration: KtNamedDeclaration) {
    checkDeclaredName(declaration)
    super.visitNamedDeclaration(declaration)
  }

  private fun checkDeclaredName(declaration: KtNamedDeclaration) {
    val identifier = declaration.nameIdentifier ?: return
    val name = identifier.text
    val hit = tokensOf(name).firstOrNull { it in dictionary } ?: return
    report(
      Finding(
        Entity.from(identifier),
        "`$name` carries abbreviated token `$hit` — spell it out.",
      ),
    )
  }

  private fun tokensOf(name: String): List<String> =
    name.split(Regex("(?<=[a-z0-9])(?=[A-Z])|_+")).map { it.lowercase() }
}
