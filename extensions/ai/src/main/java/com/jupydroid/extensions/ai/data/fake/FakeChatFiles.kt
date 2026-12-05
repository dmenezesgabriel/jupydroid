package com.jupydroid.extensions.ai.data.fake

import com.jupydroid.extensions.ai.domain.ChatFile
import com.jupydroid.extensions.ai.domain.ChatFiles
import com.jupydroid.extensions.ai.domain.ChatFilesException

/**
 * A workspace whose root holds the chats at [paths], and the ones [create] adds, [rename] moves and
 * [delete] removes.
 *
 * What the panel lists where the Space has no server: with nothing configured, no chat, so the
 * panel claims none nobody made.
 *
 * ```
 * FakeChatFiles(listOf("untitled.chat")).list() // [ChatFile("untitled.chat")]
 * FakeChatFiles(listOf("untitled.chat")).create() // ChatFile("untitled1.chat")
 * ```
 */
class FakeChatFiles(paths: List<String> = emptyList()) : ChatFiles {
  private val held = paths.toMutableList()

  override suspend fun list(): List<ChatFile> = held.map(::ChatFile)

  /** Named as jupyter_server names an untitled file: `untitled`, then `untitled1`, `untitled2`... */
  override suspend fun create(): ChatFile {
    val candidates = generateSequence(0) { it + 1 }.map { untitledAt(it) }
    val free = candidates.first { it !in held }
    held += free
    return ChatFile(free)
  }

  /** The name the untitled file at [number] takes: the first has no digit of its own. */
  private fun untitledAt(number: Int): String {
    if (number == 0) return "untitled${ChatFile.CHAT_EXTENSION}"
    return "untitled$number${ChatFile.CHAT_EXTENSION}"
  }

  /** Refused when the name is taken, as jupyter_server's `rename_file` answers 409 rather than overwrite. */
  override suspend fun rename(chat: ChatFile, name: String): ChatFile {
    val renamed = ChatFile.named(name)
    if (renamed.path in held) throw ChatFilesException("renaming a chat", "${renamed.path} already exists")
    held[held.indexOf(chat.path)] = renamed.path
    return renamed
  }

  /** Refused when the chat is not there, as jupyter_server's `delete_file` answers 404. */
  override suspend fun delete(chat: ChatFile) {
    if (!held.remove(chat.path)) throw ChatFilesException("deleting a chat", "${chat.path} does not exist")
  }
}
