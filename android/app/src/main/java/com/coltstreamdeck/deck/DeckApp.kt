package com.coltstreamdeck.deck

import android.app.Application
import com.coltstreamdeck.deck.core.DeckRepository

/**
 * Builds the repository eagerly at process start so stored hosts begin
 * connecting before the first frame is drawn - by the time the grid appears,
 * the sockets are usually already up.
 */
class DeckApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DeckRepository.get(this)
    }
}
