package com.jupydroid.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import dev.detekt.api.config
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtProperty
import java.net.URI

/**
 * One finding per declared name — class, object, function, property or parameter, catch
 * parameter included — when any of its camelCase or snake_case tokens is in the `abbreviations`
 * dictionary. The dictionary is the whole contract: idiomatic letters (`it`, `e`, `i`, `x`, …)
 * are carve-outs by never being listed. The Working Agreement's naming rule (AGENTS.md, code
 * style) as a predicate detekt can count; the counted and uncounted cases are pinned in
 * `detekt-rules/src/test/resources/cases/AbbreviatedNames.kt`.
 */
class NoAbbreviatedNames(config: Config) :
  Rule(
    config,
    "Spell the name out — the few keystrokes are cheaper than a reader guessing the shorthand.",
    URI.create("https://github.com/dmenezesgabriel/jupydroid/blob/main/AGENTS.md"),
  ) {
  private val abbreviations: List<String> by config(defaultValue = emptyList())
  private val dictionary = abbreviations.map { it.lowercase() }.toSet()

  override fun visitClassOrObject(classOrObject: KtClassOrObject) {
    checkDeclaredName(classOrObject)
    super.visitClassOrObject(classOrObject)
  }

  override fun visitNamedFunction(function: KtNamedFunction) {
    checkDeclaredName(function)
    super.visitNamedFunction(function)
  }

  override fun visitProperty(property: KtProperty) {
    checkDeclaredName(property)
    super.visitProperty(property)
  }

  override fun visitParameter(parameter: KtParameter) {
    checkDeclaredName(parameter)
    super.visitParameter(parameter)
  }

  private fun checkDeclaredName(declaration: KtNamedDeclaration) {
    val name = declaration.name ?: return
    val hit = tokensOf(name).firstOrNull { it in dictionary } ?: return
    report(
      Finding(
        Entity.from(declaration.nameIdentifier ?: declaration),
        "`$name` carries abbreviated token `$hit` — spell it out.",
      ),
    )
  }

  private fun tokensOf(name: String): List<String> =
    name.split(Regex("(?<=[a-z0-9])(?=[A-Z])|_+")).map { it.lowercase() }
}
