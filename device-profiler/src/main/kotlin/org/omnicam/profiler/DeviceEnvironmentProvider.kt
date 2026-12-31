package org.omnicam.profiler

import org.omnicam.profiler.model.DeviceEnvironment

/** Abstraction over OS environment reads so ViewModels stay unit-testable. */
interface DeviceEnvironmentProvider {
    fun read(): DeviceEnvironment
}
