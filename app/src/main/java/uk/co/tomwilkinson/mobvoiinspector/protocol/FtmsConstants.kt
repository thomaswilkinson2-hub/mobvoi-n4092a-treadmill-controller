package uk.co.tomwilkinson.mobvoiinspector.protocol

object FtmsUuids {
    const val SERVICE = "00001826-0000-1000-8000-00805f9b34fb"
    const val FITNESS_MACHINE_FEATURE = "00002acc-0000-1000-8000-00805f9b34fb"
    const val TREADMILL_DATA = "00002acd-0000-1000-8000-00805f9b34fb"
    const val TRAINING_STATUS = "00002ad3-0000-1000-8000-00805f9b34fb"
    const val SUPPORTED_SPEED_RANGE = "00002ad4-0000-1000-8000-00805f9b34fb"
    const val CONTROL_POINT = "00002ad9-0000-1000-8000-00805f9b34fb"
    const val FITNESS_MACHINE_STATUS = "00002ada-0000-1000-8000-00805f9b34fb"
}

object FtmsControlOpcode {
    const val REQUEST_CONTROL = 0x00
    const val RESET = 0x01
    const val SET_TARGET_SPEED = 0x02
    const val START_OR_RESUME = 0x07
    const val STOP_OR_PAUSE = 0x08
    const val RESPONSE_CODE = 0x80
}

object FtmsResultCode {
    const val SUCCESS = 0x01
    const val OPCODE_NOT_SUPPORTED = 0x02
    const val INVALID_PARAMETER = 0x03
    const val OPERATION_FAILED = 0x04
    const val CONTROL_NOT_PERMITTED = 0x05
}
