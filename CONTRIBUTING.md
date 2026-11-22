# Contributing to ImageOnMapReborn

Thanks for wanting to help! Bug reports, translations and code are all welcome.

## What this plugin is about

ImageOnMapReborn puts pictures on maps – and tries to do only that, well. Every change is checked against
these rules:

- **Focused** – it belongs to "pictures on maps". Shops, economies, galleries and the like are better left to
  other plugins.
- **Lightweight** – it must not slow the server down. Heavy work runs off the main thread and has limits.
- **Safe by default** – downloads, picture sizes and memory are limited, links to local networks are blocked.
- **No telemetry** – the plugin sends no data about servers. The update check only asks for the newest
  version number and can be turned off.
- **Compatible with ImageOnMap** – commands, permission names, config options and the data format follow the
  original plugin, so servers can switch without any work. They are never renamed or removed.
- **Optional** – anything a server may not want can be turned off in `config.yml` or with a permission.

## Reporting a bug

Open an issue in the [Issues](https://github.com/Optiblur/ImageOnMapReborn/issues) tab and include:

- the plugin version (`/maptool info` shows it) and the server software and version (e.g. Paper 1.21.11),
- what you did, what you expected and what happened instead,
- the error from the console, if there is one (in a code block, or on [mclo.gs](https://mclo.gs)).

## Translating

Translations are the easiest way to help – no Java needed. The plugin has English, Polish, German, Spanish,
French, Portuguese (Brazil) and Russian.

**Improving a language:** edit the file in `src/main/resources/lang/` (e.g. `de_DE.yml`) and open a Pull
Request. Small fixes are just as welcome as big ones.

**Adding a language:**

1. Copy `src/main/resources/lang/en_US.yml` and name the copy after your language, e.g. `it_IT.yml`.
2. Translate only the text in quotes. Keep the keys, the placeholders (`{0}`, `{1}`…) and the color codes
   (`&a`, `&c`, `&#RRGGBB`) as they are.
3. Some messages have plural forms (`one` / `other`). If your language needs more forms, ask in the Pull
   Request – Polish and Russian use `one` / `few` / `many`.
4. You don't have to translate everything – missing messages are shown in English.
5. Open a Pull Request. The new language is then added to the list of languages shipped with the plugin.

You can try a translation on your own server without building anything: put the file into
`plugins/ImageOnMapReborn/lang/`, set `lang: it-IT` (your language) in `config.yml` and run
`/maptool reload`.

## Changing the code

Requirements: JDK 17 or newer. Maven doesn't have to be installed – the Maven Wrapper downloads it.

```bash
./mvnw package
```

On Windows run `mvnw.cmd package`. This builds `target/ImageOnMapReborn-<version>.jar` and runs all the
tests; GitHub Actions runs them too, on Java 17, 21 and 25.

Before you start:

- **For a new feature, open an issue first**, so we can agree on the idea before you spend time on it (see
  the rules at the top).
- One Pull Request = one change. Small Pull Requests are reviewed much faster.
- Add or update tests when you change logic.
- Code comments, config comments and commit messages are in English.

## License

By contributing, you agree that your contribution is licensed under [GPL-3.0](LICENSE), like the rest of
the project.
