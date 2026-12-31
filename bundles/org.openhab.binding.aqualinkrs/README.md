# Aqualink RS Binding

This binding controls Jandy/Zodiac Aqualink RS pool and spa controllers over their RS485 serial bus.

It emulates one of the Aqualink control interfaces (an All Button keypad, OneTouch, iAqualink Touch or PDA remote) to read system state and issue commands, while also passively decoding equipment that reports on the bus (salt chlorinator, variable-speed pumps, heaters, chemistry sensors and lights).

The protocol implementation is based on the [AqualinkD](https://github.com/sfeakes/AqualinkD) project.

The binding connects either to a directly attached serial adapter (for example `/dev/ttyUSB0`) or to a serial-over-network bridge such as `ser2net` using a `tcp://host:port` URL.
If the connection cannot be opened or drops, the binding keeps retrying and the Thing is OFFLINE until the panel responds again.

## Supported Things

- `panel`: The Aqualink RS controller. This is a bridge Thing representing the connection to the panel and all of its equipment, exposed as channel groups (pool, spa, heaters, auxiliaries, chlorinator, pumps, lights, chemistry, temperatures and system).

## Discovery

There is no automatic discovery.
The serial or network connection must be configured manually.
The binding does detect the panel model and the equipment present on the bus once connected, and only populates the channels that apply.

## Thing Configuration

### `panel` Thing Configuration

| Name             | Type    | Description                                                                                                          | Default | Required | Advanced |
|------------------|---------|----------------------------------------------------------------------------------------------------------------------|---------|----------|----------|
| connection       | text    | Serial device path (e.g. `/dev/ttyUSB0`) or a network URL (e.g. `tcp://192.168.1.50:2001`)                           | N/A     | yes      | no       |
| controlInterface | text    | `auto`, `allbutton`, `onetouch`, `iaqtouch` or `pda`, see [Control Interfaces](#control-interfaces)                  | auto    | no       | no       |
| tempUnit         | text    | Temperature unit reported by the panel: `F` or `C`                                                                   | F       | no       | no       |
| deviceId         | text    | Hex address to emulate, see [Control Interfaces](#control-interfaces)                                                | N/A     | no       | yes      |
| readChlorinator  | boolean | Decode salt chlorinator (SWG) messages on the bus                                                                    | true    | no       | yes      |
| readPumps        | boolean | Decode variable-speed pump messages (Jandy and Pentair)                                                              | true    | no       | yes      |
| readHeaters      | boolean | Decode JXi/LX heater and heat-pump messages                                                                          | true    | no       | yes      |
| readChemistry    | boolean | Decode chemistry (pH/ORP) and chemical feeder messages                                                               | true    | no       | yes      |
| readLights       | boolean | Decode Jandy color light messages                                                                                    | true    | no       | yes      |
| frameDelay       | integer | Delay in milliseconds between transmitted frames on a busy bus                                                       | 0       | no       | yes      |
| enableIaqualink  | boolean | Only for `iaqtouch` without an iAqualink gateway. Requests the status a gateway would. Knocks a real gateway offline | false   | no       | yes      |

### Control Interfaces

| `controlInterface`    | Default address | Reads | Commands                                                             |
|-----------------------|-----------------|-------|----------------------------------------------------------------------|
| `auto` or `allbutton` | 0x0a            | yes   | Circuits, pool and spa heaters, setpoints, chlorinator output, clock |
| `iaqtouch`            | 0x31            | yes   | As above, plus scenes, light modes and chlorinator boost             |
| `onetouch`, `pda`     | any in range    | yes   | None                                                                 |

The keypad is recommended.
It presses the key for one circuit and confirms the change from the panel's status lights.
Use `iaqtouch` only if the panel polls the address, since it works by pressing buttons on menu pages.

The emulated address must not be used by another device.
Set `deviceId` to choose another one: 0x08-0x0b for the keypad, 0x30-0x33 for iAqualink Touch.

If an iAqualink gateway is present, the binding also reads the status the panel sends to it, which adds scene states and temperatures.

### Limitations

- Aux 4 to 7 are wrong on RS-12 and RS-16 panels with the keypad interface, because those panels use a different status light layout.
  Do not use these channels on such panels.
- Panels for a single body of water, which name their setpoints TEMP1 and TEMP2, can be read but their setpoints cannot be changed with the keypad.
- Chlorinator output changes in steps of 5% and other values are rounded.

## Channels

Channels are organised into groups. The most commonly used channels are listed below.

| Channel              | Type                 | Read/Write | Description                              |
|----------------------|----------------------|------------|------------------------------------------|
| pool#power           | Switch               | RW         | Filter pump / pool circuit               |
| pool#temperature     | Number:Temperature   | R          | Pool water temperature                   |
| pool#setpoint        | Number:Temperature   | RW         | Pool heater setpoint                     |
| spa#power            | Switch               | RW         | Spa circuit                              |
| spa#temperature      | Number:Temperature   | R          | Spa water temperature                    |
| spa#setpoint         | Number:Temperature   | RW         | Spa heater setpoint                      |
| heaters#poolHeater   | Switch               | RW         | Pool heater                              |
| heaters#spaHeater    | Switch               | RW         | Spa heater                               |
| heaters#solarHeater  | Switch               | R          | Solar heater                             |
| auxN#power           | Switch               | RW         | Auxiliary circuit N                      |
| sceneN#power         | Switch               | RW         | OneTouch scene N (`iaqtouch` to run)     |
| swg#enabled          | Switch               | RW         | OFF sets 0%, ON restores the last output |
| swg#percent          | Dimmer               | RW         | Chlorinator output percentage            |
| swg#salt             | Number:Dimensionless | R          | Salt level (ppm)                         |
| swg#status           | String               | R          | Chlorinator status                       |
| swg#boost            | Switch               | RW         | Boost mode (`iaqtouch` to change)        |
| pumpN#rpm            | Number               | R          | Pump speed (RPM)                         |
| pumpN#watts          | Number:Power         | R          | Pump power draw                          |
| lightN#mode          | String               | RW         | Light mode (`iaqtouch` to change)        |
| chem#ph              | Number               | R          | pH reading                               |
| chem#orp             | Number               | R          | ORP reading (mV)                         |
| temps#air            | Number:Temperature   | R          | Air temperature                          |
| temps#freezeSetpoint | Number:Temperature   | R          | Freeze protection setpoint               |
| system#connection    | String               | R          | Connection state                         |
| system#serviceMode   | Switch               | R          | Panel service mode active                |

Auxiliaries, pumps, lights and scenes keep the channel group they were first given.
The order is stored in the Thing properties and starts over when `controlInterface` changes.
For a Thing defined in a file it also starts over when openHAB restarts.

## Full Example

### Thing Configuration

```java
Bridge aqualinkrs:panel:pool "Pool Controller" [ connection="tcp://192.168.1.50:2001", controlInterface="allbutton", tempUnit="F" ]
```

### Item Configuration

```java
Switch   Pool_Pump      "Filter Pump"            { channel="aqualinkrs:panel:pool:pool#power" }
Number:Temperature Pool_Temp "Pool Temperature"  { channel="aqualinkrs:panel:pool:pool#temperature" }
Number:Temperature Pool_Set  "Pool Setpoint"     { channel="aqualinkrs:panel:pool:pool#setpoint" }
Dimmer   Pool_SWG       "Chlorinator [%d %%]"    { channel="aqualinkrs:panel:pool:swg#percent" }
String   Pool_SWG_State "Chlorinator Status"     { channel="aqualinkrs:panel:pool:swg#status" }
```
