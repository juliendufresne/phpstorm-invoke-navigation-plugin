# PHP __invoke Navigation

A PhpStorm plugin: Cmd/Ctrl+Click (Go to Declaration) where an invokable object meets its arguments jumps to the
class's `__invoke()` method.

![Cmd+Click on the parentheses of invokable calls jumps to __invoke()](docs/demo.gif)

```php
($this->handler)($args);    // click on )(
$callback($args);           // click on (
$this->getHandler()($args); // click on )(

($this->handler)            // a call split over two lines:
    ($args);                // click on ) or (
```

Hovering with Cmd/Ctrl held underlines the element the IDE finds next to the pointer: usually the `)` before the
arguments, or the name just before the parenthesis (`$callback` in `$callback($args)`). Clicking `handler`,
`$callback`, the arguments or the other parentheses keeps the default behavior. Union types offer every matching
`__invoke()`, and inherited `__invoke()` methods are found.

## Build

The plugin zip is plain JVM bytecode, so a zip built on one OS installs on any OS. Build wherever is convenient.

Gradle needs a JDK 25. PhpStorm's bundled JBR works, or use any other JDK 25 install. Pass `-PphpstormPath` to
compile against a local PhpStorm, or drop it to download PhpStorm 2026.3.1 instead.

### macOS

```sh
export JAVA_HOME=~/Applications/PhpStorm.app/Contents/jbr/Contents/Home
./gradlew buildPlugin -PphpstormPath=$HOME/Applications/PhpStorm.app
```

### Linux

`phpstormPath` is the PhpStorm install directory (the one containing `bin/` and `product-info.json`). Common
locations:

- Toolbox: `~/.local/share/JetBrains/Toolbox/apps/phpstorm`
- Tarball: wherever it was extracted, for example `/opt/PhpStorm-263.xxxx`
- Snap: `/snap/phpstorm/current`

```sh
PHPSTORM=~/.local/share/JetBrains/Toolbox/apps/phpstorm
export JAVA_HOME=$PHPSTORM/jbr
./gradlew buildPlugin -PphpstormPath=$PHPSTORM
```

### Output

The plugin zip is written to `build/distributions/`. Install it with Settings > Plugins > gear icon > Install Plugin
from Disk.

Other tasks: `./gradlew test` runs the tests, `./gradlew runIde` starts a sandboxed PhpStorm with the plugin loaded.
`./gradlew verifyPlugin` downloads the supported PhpStorm versions and fails if the plugin is incompatible with one of
them, or uses internal or experimental API. It runs on every pull request, and before each release.
