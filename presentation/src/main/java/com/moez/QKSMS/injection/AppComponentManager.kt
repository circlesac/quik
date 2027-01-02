/*
 * Copyright (C) 2017 Moez Bhatti <moez.bhatti@gmail.com>
 *
 * This file is part of QKSMS.
 *
 * QKSMS is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * QKSMS is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with QKSMS.  If not, see <http://www.gnu.org/licenses/>.
 */
package dev.octoshrimpy.quik.injection

import dev.octoshrimpy.quik.common.QKApplication
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal lateinit var appComponent: AppComponent
    private set

internal object AppComponentManager {

    private val initialized = CountDownLatch(1)

    fun init(application: QKApplication) {
        appComponent = DaggerAppComponent.builder()
                .appModule(AppModule(application))
                .build()
        initialized.countDown()
    }

    /**
     * Waits until [init] has built [appComponent]. A binder call into an exported provider can run on
     * a binder thread before QKApplication.onCreate has called [init], when the call itself started
     * the process. Returns false if that does not happen within [timeoutMs].
     */
    fun awaitInit(timeoutMs: Long): Boolean = initialized.await(timeoutMs, TimeUnit.MILLISECONDS)

}