# Teensy 4.0 LoRa Bridge

USB Serial to RFM95W LoRa bridge for BitChat.

## Hardware

Parts: Teensy 4.0, RFM95W module (915MHz for US, 868MHz for EU), an antenna for the RFM95W, jumper wires.

### Wiring

| Teensy 4.0 | RFM95W |
|---|---|
| 3.3V | VCC |
| GND | GND |
| Pin 10 | NSS (CS) |
| Pin 11 | MOSI |
| Pin 12 | MISO |
| Pin 13 | SCK |
| Pin 14 | DIO0 |
| Pin 15 | RST |

⚠️ **IMPORTANT**: Always connect an antenna before powering on! Transmitting without an antenna can damage the radio.

## Flashing

### Option 1: PlatformIO (Recommended)

1. Install [PlatformIO](https://platformio.org/): the "PlatformIO IDE" extension for VS Code, or `pip install platformio`.
2. Build and upload:
   ```bash
   cd firmware/teensy-lora
   pio run -t upload
   ```
3. When prompted, press the button on the Teensy to enter bootloader mode.

### Option 2: Arduino IDE + Teensyduino

1. Install [Arduino IDE](https://www.arduino.cc/en/software) and [Teensyduino](https://www.pjrc.com/teensy/td_download.html).
2. Install the LoRa library: Sketch → Include Library → Manage Libraries, search "LoRa" by Sandeep Mistry.
3. Open `src/main.cpp` in Arduino IDE.
4. Select Tools → Board → Teensy 4.0 and Tools → USB Type → Serial.
5. Click Upload, then press the button on the Teensy when the Teensy Loader window appears.

### Option 3: Teensy Loader (pre-built hex)

1. Build the hex file:
   ```bash
   pio run
   ```
   The hex file will be at `.pio/build/teensy40/firmware.hex`
2. Download [Teensy Loader](https://www.pjrc.com/teensy/loader.html) and select the .hex file.
3. Press the button on the Teensy to flash.

## Testing

1. Connect the Teensy to the computer via USB.
2. Open a serial monitor at 115200 baud.
3. You should see:
   ```
   # Teensy LoRa Bridge v1.0
   # Initializing RFM95W...
   # LoRa ready at 915.00 MHz
   # Ready!
   ```
4. The LED blinks 3 times when ready.

## Protocol

Binary protocol over USB Serial.

### TX (Host → Teensy)
```
Byte 0:    0x01 (CMD_TX)
Byte 1-2:  Length (little-endian, max 250)
Byte 3+:   Payload
```

### RX (Teensy → Host)
```
Byte 0:    0x02 (CMD_RX)
Byte 1-2:  Length (little-endian)
Byte 3:    RSSI (signed int8)
Byte 4:    SNR (signed int8)
Byte 5+:   Payload
```

### Config Response
```
Byte 0:    0x03 (CMD_CONFIG)
Byte 1:    Status (0x00 = success)
```

### Ping/Pong
```
TX: 0x04 (CMD_PING)
RX: 0x05, 0x00 (CMD_PONG, success)
```

## Troubleshooting

- **LED blinks rapidly (10 times)**: radio init failed. Check the SPI wiring (MOSI, MISO, SCK, CS), the RST and DIO0 connections and the 3.3V supply to the RFM95W.
- **Short range**: check the antenna and its connection. Reduce TX power only if the devices are very close.

## Configuration

Edit these in `src/main.cpp`:

```cpp
#define RF95_FREQ      915E6  // 915 MHz - US frequency
#define TX_POWER       17     // dBm (max 20 for RFM95W)
#define SPREADING      9      // SF7-12
#define BANDWIDTH      125E3  // 125 kHz
#define CODING_RATE    5      // 4/5
#define SYNC_WORD      0xBC   // BitChat network ID
```

All devices must use the same frequency and spreading factor.
