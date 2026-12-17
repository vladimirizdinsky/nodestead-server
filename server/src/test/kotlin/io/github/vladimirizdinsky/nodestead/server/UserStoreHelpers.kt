package io.github.vladimirizdinsky.nodestead.server

import io.github.vladimirizdinsky.nodestead.server.users.User
import io.github.vladimirizdinsky.nodestead.server.users.UserStore

/** All users, without those whose invitation expired unredeemed (they are purged). */
fun UserStore.listUsers(): List<User> = listEntries().map { it.user }
