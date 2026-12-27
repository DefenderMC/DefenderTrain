# DefenderTrain 🚄

**A bullet train for survival Minecraft. Lay the track, craft the train, drive it. No mods for players.**

![The bullet train under its overhead wire](docs/train.png)

<sub>Pictures are drawn from the plugin's own models, not taken in the game.</sub>

**New here?** [Install it](#install), then follow [the guide](#the-guide). It explains every item and every button.

## What it can do

- **Your own track**: click where it starts and where it ends, and it lays straight track, curves and slopes
- **A real train**: 62 blocks long, with doors, seats, light inside and a driver's seat at both ends
- **Autopilot**: pick a station, and it drives there and stops by itself
- **Stations**: give them a name, and call the train from the sign
- **Electric power**: overhead wire. With [DefenderPower](https://github.com/DefenderMC/DefenderPower), the trains need a real power station
- **Building machines**: a bridge builder, a boring machine for tunnels, and a plan that builds a small station

![The train in a curve](docs/curve.png)

![The train with open doors at a platform](docs/doors.png)

![Inside the train at night](docs/inside.png)

## Install

1. Download the jar from [Releases](https://github.com/DefenderMC/DefenderTrain/releases) and put it into the `plugins` folder of your Paper server.
2. Set [DefenderPack](https://github.com/DefenderMC/DefenderPack) as the server's resource pack. [Here is how](https://github.com/DefenderMC/DefenderPack#how-to-install-it). Without it the items and screens look broken.
3. Restart.

Optional: DefenderPower. Without it no train needs power.

## The guide

1. [Lay the track](#1-lay-the-track)
2. [Build the train](#2-build-the-train)
3. [Make a station](#3-make-a-station)
4. [Drive it](#4-drive-it)
5. [Power for the train](#5-power-for-the-train)
6. [Bridges and tunnels](#6-bridges-and-tunnels)
7. [A platform for your station](#7-a-platform-for-your-station)
8. [Build together](#8-build-together)
9. [It does not work?](#it-does-not-work)

Everything can be crafted in survival, and all recipes are in the recipe book. Admins get all the parts with `/train kit`.

### 1. Lay the track

You need a **Track Layer** and **Track**. One Track is one block of the line, and you get 8 for each craft.

<img src="docs/recipes/layer.png" width="400" alt="Track Layer: compass on top, redstone, block of iron, redstone, iron shovel below"> <img src="docs/recipes/track.png" width="400" alt="Track: iron ingot, iron nugget, iron ingot, then 6 smooth stone. Gives 8">

![Right-click the start, right-click the end, right-click once more](docs/how-track.png)

1. Hold the Track Layer and **right-click the ground** where the track starts.
2. **Right-click where it ends**, at most 130 blocks away. Gold dots show the way. Red dots mean that something is in the way, and the text over your hotbar says what.
3. **Right-click once more** to build it.
4. You can go on from there straight away. **Left-click** when you want to stop.

| You want | Do this |
|---|---|
| A curve | Click a place to the side, at the same height. It needs at least 30 blocks each way |
| A slope | Click a place that is higher or lower, straight ahead. 1 block up needs 28 blocks of track, 10 blocks up need 96 |
| To make a track longer | Click its open end, where the red bumper is |
| To join two tracks | Start at one open end and finish at the other |
| Your track back | Shift + right-click it with the Track Layer |
| Friends who may build too | Shift + right-click the air with the Track Layer |

### 2. Build the train

A train has 4 parts: **2 Train Noses, 1 Middle Car and 1 Electric Engine**.

<img src="docs/recipes/nose.png" width="400" alt="Train Nose: redstone lamp, glass, redstone lamp, block of iron, red dye, block of iron, block of iron, minecart, block of iron"> <img src="docs/recipes/middle.png" width="400" alt="Middle Car: block of iron, gold ingot, block of iron, glass, red wool, iron door, minecart, block of iron, minecart">

<img src="docs/recipes/engine.png" width="400" alt="Electric Engine: block of iron, block of copper, block of iron, diamond, netherite ingot, diamond, piston, block of redstone, piston">

![Nose, middle car, nose, engine, on 62 blocks of straight track](docs/how-train.png)

1. Find a place where the track is **straight and level for 62 blocks**. That is how long the train is.
2. Right-click the track with a **Train Nose**.
3. Right-click again with the **Middle Car**, then the second **Train Nose**, then the **Electric Engine**. The game tells you which part is next.

One train fits on a line. To get the parts back, park it, let everybody out, then Shift + right-click it and press **Take apart**.

### 3. Make a station

<img src="docs/recipes/station.png" width="400" alt="Station: iron ingot, glass, iron ingot, redstone, compass, note block, iron ingot, gold ingot, iron ingot">

![The sign stands 3 to 8 blocks beside the middle of the train](docs/how-station.png)

1. Right-click the ground with a **Station**, 3 to 8 blocks beside a straight, level track. The train stops with its middle beside the sign.
2. A window opens. Type the **name**, pick the side where the **doors** open, and press **Save**.
3. Make a second station further down the line, so the train has somewhere to go.

Right-click the sign later to change it or pick it up. **Call the train** brings the empty train to you.

### 4. Drive it

1. Right-click a **door**. It opens, and you can walk in.
2. Right-click a **seat**. In the front seat you drive, everywhere else you are a passenger.
3. **The easy way:** press **F** and pick a station. The train closes its doors, drives there and stops by itself.
4. **By hand:** close the doors with **D**, then use these keys.

![The keys for driving](docs/how-keys.png)

- Tap W or S for one step, or hold it. The lever has 5 steps for power and 3 for the brake.
- S while the train stands and the lever is in the middle makes it drive **backwards**.
- The train slows down by itself for curves and at the end of the track.
- The doors only open where the track is straight and level.
- The top speed is 108 km/h.

### 5. Power for the train

**Without the plugin [DefenderPower](https://github.com/DefenderMC/DefenderPower) you can skip this part.** Then no train needs power.

With DefenderPower every train needs a wire over the track and a power station.

<img src="docs/recipes/pole.png" width="400" alt="Wire Pole: iron ingot, iron ingot, copper ingot, iron ingot, empty, copper ingot, smooth stone. Gives 2">

1. Right-click the track with **Wire Poles**. You see where they will stand, and how many you need. It is about one for every 15 blocks, and more in curves.
2. Right-click the track again to build them. The wire hangs itself up. It needs 6 free blocks over the track.
3. Build a power station and bring its power to a **Depot Transformer** beside the line, within 16 blocks of a wire pole. The [guide of DefenderPower](https://github.com/DefenderMC/DefenderPower#6-power-for-a-train) shows how.

Shift + right-click the track with a Wire Pole to take the wire down.

**When the power goes out on the way:**

- With a **Depot Battery**, the train drives on at 40 km/h. The driver sees DEPOT BATTERY.
- Without one, or when it is empty, the train rolls slowly to the next station and waits there. On a line with a Depot Transformer that is at most 20 km/h.

 An admin can change all of this with `/train power`.

### 6. Bridges and tunnels

![The Bridge Builder and the Boring Machine](docs/machines.png)

Both machines stand on the **open end of a track**, where the red bumper is. They build, and lay the track as they go. Both work the same way.

<img src="docs/recipes/bridger.png" width="400" alt="Bridge Builder: block of iron, piston, block of iron, dispenser, chest, dispenser, iron ingot, redstone, iron ingot"> <img src="docs/recipes/borer.png" width="400" alt="Boring Machine: diamond pickaxe, block of iron, diamond pickaxe, piston, blast furnace, piston, block of iron, minecart with chest, block of iron">

1. **Right-click the end of the track** with the machine. An arrow shows which way it will drive. Look the other way to turn it.
2. Press **Build straight** (or **Dig straight**) and pick how long. The Bridge Builder also asks how high.
3. A window shows what it needs. Press **Open its box** and put that in.
4. Close the window to see dots where it will go.
5. Right-click the machine and press **START**. Stay within 96 blocks, or it waits for you.
6. When it is done, right-click it, press **More** and **Pick up**. Then you can use it again.

| Machine | What goes in its box |
|---|---|
| Bridge Builder | Track, and full building blocks such as stone, bricks, planks or concrete. The big white viaduct needs more than 25 blocks for each block of its length. **More** has a light bridge that needs about 7 |
| Boring Machine | Track, and coal or charcoal: 1 for every 5 blocks. Also some full blocks for the floor, where there is no ground |
| Both | Lamps if you want light: sea lanterns, glowstone, shroomlights, froglights or jack o'lanterns |

Good to know:

- The Boring Machine keeps what it digs. The first time it asks whether you want everything or only the ores.
- It closes off water and lava by itself.
- Machines never dig through chests, spawners or bedrock. They stop and tell you where the problem is. Fix it and press **GO ON**.
- **More** also has **With curves**, **Turn around** and, for a tunnel, **Up or down**.

#### Goal Flag: say where it should come out

<img src="docs/recipes/flag.png" width="400" alt="Goal Flag: empty, blue wool, blue wool, empty, stick, blue wool, empty, iron ingot, empty">

1. Go to the place where the bridge or tunnel should end.
2. **Look the way the track should go on**, then right-click the ground with the flag.
3. Go back to the machine, right-click it and press **Go to my flag**. It works out the curves and slopes by itself, or tells you how to move the flag.

### 7. A platform for your station

The **Station Plan** builds a small platform with stairs, benches, lamps and a roof. It is 44 blocks long and 4 wide.

<img src="docs/recipes/plan.png" width="400" alt="Station Plan: paper, blue dye, paper, compass, glass, clock, paper, iron ingot, paper">

1. Right-click a straight, level track with it, on the side where the platform should be.
2. Press **Open its box** and put blocks in. It is about 400 blocks, the window shows the exact number. You can put other blocks in for the edge and the roof, and 3 lamps.
3. Press **BUILD IT** and stay near. **Other side** moves it across the track, and **More** can leave the roof away.
4. You get the plan back when it is done. The sign is not part of it, so place a **Station** too.

### 8. Build together

The **Project Chest** collects things for a big project. Its board shows everybody what is still missing.

<img src="docs/recipes/chest.png" width="400" alt="Project Chest: iron ingot, oak sign, iron ingot, chest, book, chest, iron ingot, redstone, iron ingot">

1. Place it where everybody can see it.
2. Right-click it, press **More** and **Change the list**. Say how long your tunnel or bridge should be, and press **Make the list**.
3. Your friends right-click it and press **Give what is needed**. It takes only what is missing.
4. Right-click your machine, press **More** and turn **Project chest** ON. Now the machine takes its things out of the chest.

### It does not work?

| Problem | Answer |
|---|---|
| "Too close to another track" | Leave 2 free blocks, or go 6 blocks over it |
| "A train needs 62 blocks of straight, level track here" | Curves and slopes don't count. Make the straight part longer |
| W does nothing | Close the doors with D. Then let go of W and press it again |
| "3 trains are driving already" | Wait until one stops. An admin can change the number with `/train trains` |
| "No power" | Every part of the line needs a wire, and the power station needs fuel |
| I can't stand up | Wait until the train has stopped, on straight and level track |
| A track can't be broken | Pick it up: Shift + right-click it with the Track Layer |

## Commands

| Command | What it does |
|---|---|
| `/train kit` | All the parts, and a power station when DefenderPower is there |
| `/train line` | Builds a whole line with two stations and curves, to try it |
| `/train track <100-3000>` | Lays that many blocks of straight track |
| `/train car` | Puts a finished train on the track you stand at |
| `/train speed <1-30>` | Top speed in blocks per second. 30 is 108 km/h |
| `/train smooth <1-10>` | How softly the train glides for the players |
| `/train trains <1-50>` | How many trains may drive at once. It starts with 3 |
| `/train power <all\|electric>` | Whether every train needs power, or only those on the wire |
| `/train power crawl <5-60>` | How fast a train rolls to the next station without power, in km/h |
| `/train power push <on\|off>` | Whether a train without power may speed up to that |
| `/train stats` | What the trains cost the server |
| `/train remove` | Takes away the track you stand at, with its stations and train. Nobody gets anything back |

Permission: `defender.train` (OPs have it). Players need no permission to craft, build and drive.

## Build it yourself

You need Java 21 or newer and Maven.

```
mvn package
```

The jar is then `target/DefenderTrain-1.3.1.jar`. The code of DefenderPower is not needed: the small part that both use is in `src/main/java/smp/defender/power/api`. It is not put into the jar, because the real one comes from DefenderPower.

## Good to know

- Everyone may ride and drive. You can change that to only you and your friends.
- Only you and your friends can change your track and stations: Shift + right-click the air with the Track Layer.
- One train fits on a line.
- The recipes and the numbers for power are still a first version and may change.
- The inner names `stalin:` and `stalinradio` are from the first version. Items that players already own depend on them, so they stay.
- If the server used the plugin under its old name, StalinTrain, its folder is copied over at the first start.

## About

Made by Defender_XD1 for our own SMP, with a lot of help from AI. Tested on Paper 26.3.

## Licence

[GPL-3.0](LICENSE).
