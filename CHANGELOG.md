# Raid:Stormfall 0.19.1

## English

Changes since 0.19.0. This release combines the intervening local test builds.

- **Bunker power:** Added cable clamps with four independent lanes and support for floors, walls and ceilings. Added a dyeable auxiliary display with an energy bar, charge percentage and module count. The calibration module now has its own VBOT-style screen, a two-axis grid and on-screen controls. Successful calibration applies a single ×2 bonus to the supported device.
- **Models and inventory:** Updated the approved models and finishes for VBOT, VEOT, the recycler, auxiliary display, calibration module, cable clamps, energy storage, energy cells and ten crate types. Supported finishes are selected with Minecraft dyes. Redyeing preserves module state and disk contents. Energy cells are centered in hand again and protrude slightly when seated. The creative inventory separates disks and equipment by category.
- **Terminals:** Escape exits the terminal and preserves the open windows and selected disk. VBOT remembers scanned disks until they are removed, including after rejoining. Open windows and their data remain visible on in-world monitors without entering the terminal. Password-protected windows stay private. The admin desktop supports draggable icons and multiple windows.
- **Floppies:** Data CDs now use 16 dyeable floppy models with a drawable label. The label stays visible in hand and survives recoloring, placement and transfer. Floppies can be placed and stacked on supported horizontal surfaces. VBOT accepts one disk at a time. Shift + right-click the drive to eject and immediately swap disks. Existing terminals with multiple disks can eject them one by one.
- **Lockers:** Wired lockers preserve one selected inventory stack for 30 energy when the player dies, provided the door is shut and the locker is empty. The amber slot picker marks the chosen slot in the inventory and hotbar. The door follows the player's gaze while they hold right-click on the handle. Lockers can sit side by side or stack within a block.
- **Audio and fixes:** Fixed VBOT sounds that Minecraft could not decode. Boot, fan, keyboard and drive audio play at close range and fade by three blocks. The steady fan is slightly quieter than in the previous test build. Fixed the energy storage lever crash and creative inventory highlighting. Removed outdated prompts for disk ejection.
- **Mod ID and credits:** The namespace is now `raidstormfall`. Credits are labeled **VSC (VANT Supply Credits)**. Worlds from the old `raidfrontier` namespace need migration before opening with this build.

## Русский

Изменения с 0.19.0. В релиз вошли промежуточные локальные сборки.

- **Энергосеть бункера.** Добавлены укладчики с четырьмя независимыми дорожками для пола, стен и потолка. Вспомогательный экран показывает полоску энергии, процент заряда и количество модулей. У модуля калибровки свой экран в стиле VBOT, координатная сетка и кнопки управления. Успешная калибровка один раз даёт устройству бонус ×2.
- **Модели и инвентарь.** Обновлены согласованные модели и расцветки VBOT, VEOT, переработчика, вспомогательного экрана, модуля калибровки, укладчика, энергохранилища, энергоячеек и десяти типов ящиков. Расцветки выбираются ванильными красителями. Перекраска сохраняет состояние устройств и данные дискет. Ячейка снова правильно сидит в руке и слегка выступает из гнезда. Дискеты и оборудование разнесены по разделам креатива.
- **Терминалы.** Escape сразу выводит из терминала и сохраняет открытые окна и выбранную дискету. VBOT помнит найденные дискеты до их извлечения, в том числе после перезахода. Окна и данные видны на мониторе в мире без входа. Приложения под паролем остаются скрытыми. В админском меню можно перетаскивать иконки и открывать несколько окон.
- **Дискеты.** Накопители теперь выглядят как дискеты 16 цветов с наклейкой для рисования. Наклейка видна в руке, рисунок сохраняется при перекраске, размещении и передаче. Дискеты можно складывать стопкой на горизонтальных поверхностях. VBOT принимает по одной дискете. Shift + ПКМ по дисководу вынимает её, после чего сразу можно вставить другую. Из старых терминалов с несколькими дискетами их можно вынуть по очереди.
- **Шкафчики.** Подключённый шкафчик сохраняет одну выбранную стопку при смерти за 30 энергии, если дверца закрыта и внутри свободно. Выбранный слот подсвечивается янтарным в инвентаре и на хотбаре. Пока зажата ПКМ на ручке, дверца следует за взглядом. Шкафчики можно ставить вплотную и друг на друга внутри блока.
- **Звук и исправления.** Исправлены файлы звуков VBOT, которые Minecraft не мог декодировать. Запуск, гул, клавиши и дисковод слышны вблизи и затихают к трём блокам. Постоянный гул немного тише, чем в предыдущей тестовой сборке. Исправлен вылет при использовании рычага энергохранилища и подсветка всей сетки креатива. Убраны устаревшие подсказки об извлечении дискеты.
- **ID мода и валюта.** Новый ID мода — `raidstormfall`. Валюта называется **VSC (VANT Supply Credits)**. Карты со старым ID `raidfrontier` нужно перенести перед открытием с этой сборкой.

# Raid:Stormfall 0.19.0

## English

- The two-block bunker recycler draws 15 energy per cycle from wired power. It can connect directly to an enabled energy storage unit. Without wiring, a cycle draws 30 energy from its own cells.
- Hold the recycler's physical button for three seconds. The rollers rotate and draw the items into the gap. Percentage messages have been removed.
- The recycler writes credits onto blank data discs and tops up existing wallets. Each wallet holds up to 10,000 credits. Excess remains in the recycler, and the disc stays hidden inside the drive until ejection.
- Recycler cells are inserted at the physical sockets through the alignment minigame. Seated cells protrude slightly. The separate warning prompt for cell extraction has been removed.
- The power cable has a new pixel-art inventory icon. VBOT and VEOT use compact 3D item models with visible front panels in the inventory and in first-person view.

## Русский

- Двухблочный переработчик расходует 15 единиц энергии за цикл от сети. Его можно подключить напрямую к включённому энергохранилищу. Без провода цикл расходует 30 единиц из собственных ячеек.
- Кнопку переработчика нужно удерживать три секунды. Валы вращаются и постепенно затягивают предметы в зазор. Сообщения с процентами убраны.
- Переработчик записывает кредиты на пустые диски и пополняет уже записанные кошельки. Каждый кошелёк вмещает до 10 000 кредитов. Излишек остаётся в переработчике, а диск скрыт внутри дисковода до извлечения.
- Ячейки вставляются в гнёзда переработчика через мини-игру на выравнивание и после установки слегка выступают. Отдельное предупреждение при извлечении ячеек убрано.
- У провода новая пиксельная иконка. У VBOT и VEOT компактные объёмные модели с видимой передней панелью в инвентаре и от первого лица.

# Raid:Stormfall 0.17.27

## English

- Added the two-block bunker recycler with a hand-fed stack, a three-second button hold, local or wired power, and credit discs. Energy wires have square profiles and accept dyes. Removed the cell warning dialog.
- The disc editor lists only supported bunker upgrades.
- Wired energy storage counts as a bunker module. VBOT shows stored charge separately from charge available through enabled wiring.
- Storage levers rotate smoothly and keep their intermediate position on release. Power changes at the endpoints.

- Added eight-slot energy storage, a lever operated by holding right-click and looking up or down, and block-free terminal wiring that can be removed with shears.

- VBOT ownership no longer restricts access. Startup and fan audio are louder up close and fade smoothly to silence at three blocks.

- Players turn smoothly toward VBOT and VEOT. Key, startup and fan sounds are audible within three blocks of either terminal. VBOT also has drive sounds.

- VBOT cell removal requires confirmation in Settings followed by Shift-right-click on the cell.

- VBOT and VEOT guide the player to the keyboard and hold their position while operating it. Nearby players can see the operator reach for the keys and type.

- Observers see the energy cell only at the VBOT socket during insertion. VBOT menus admit one player at a time and become available to another player after the session closes.

- VBOT cell insertion now takes place at the physical socket. Align with WASD, push with Space, and avoid impacts to retain charge. Nearby players can see the insertion.

- Oxide energy cells have a 3D model and mount in the VBOT power bay. The Bunker app shows charge and wired modules. Freezing has been retired.

- VEOT uses the Arsenal model, supports Tide and Smelter dye variants, and operates from its keyboard and single power switch.

- VBOT boots to a live desktop, remembers open windows, switches off after five idle minutes, and lights its active power button. A terminal accepts one operator at a time.

- VBOT zoom follows the point under the cursor while keeping the camera facing the monitor. Hovering over the monitor shows a compact amber pixel pointer.

- VBOT starts with the Night model. White dye selects Polar, purple dye selects Lab, and other dyes tint the Night casing.

- VBOT is operated on the block monitor. Keyboard moves the camera to the screen, and other players see the live UI. ON and OFF control power. Drive handles CD insertion and collection after ejection.

- The VBOT music player imports MP3 files from the local computer via FFmpeg. Imported audio is stored with the server world and streamed to nearby clients.

- VPFT records PIN attempts and gives separate exact and misplaced counts. Approved connections support direct group invitations. Terminal icons use square pixels.

- Players register a unique roleplay name and starting age. Administrators can reopen the name form with `/raididentity rename <player>`.

- VPFT adds a handheld VANT interface, deployment and personnel data, radio, memory, five firmware modules, and connections to VBOT and nearby players.

- VPFT has narrower proportions, smaller app windows and a centered VANT logo. VPFT, VBOT and VEOT blur the background behind their interfaces.

- A black, one-pixel-thick cable connects the VPFT to the terminal or the other player. Nearby players can see the cable until the connection ends.

- Buttons in VPFT, VBOT and VEOT use the same style and fit their labels.

- A single CD Data Drive carries files. Transferring a file onto a CD or installing a firmware file moves it from the VBOT desktop after the operation succeeds.

- The connected VPFT folder accepts firmware and files. Firmware, records and music appear in their own sections after a successful transfer.

- VBOT and VPFT music players support playlists and seeking. Custom tracks reference sound events installed through a resource pack.

- VPFT applications open by clicking their desktop icons. Icons and application windows can be moved with the mouse. VBOT and VEOT use a smaller fixed layout and restore windows on reopening during the same connection.

## Русский

- Добавлен двухблочный переработчик. Принимает стак вручную, запускается удержанием кнопки, питается от сети или ячеек и записывает кредиты на диск. Провода квадратные и перекрашиваются. Убрано предупреждение при извлечении ячеек.
- При создании дисков отображаются только действующие улучшения бункера.
- Подключённые энергохранилища учитываются в счётчике модулей VBOT. Терминал показывает их общий заряд и заряд, доступный через включённую сеть.
- Рычаг энергохранилища поворачивается плавно и сохраняет промежуточный угол после отпускания. Питание переключается в крайних положениях.

- Добавлены энергохранилище на восемь ячеек, рычаг с управлением взглядом при зажатой ПКМ и проводка между контактами. Провода снимаются ножницами.

- Снята привязка VBOT к владельцу. Запуск и вентилятор слышны лучше у корпуса, а в трёх блоках звук плавно затихает.

- Игрок плавно разворачивается к VBOT и VEOT. Звуки клавиш, запуска и вентилятора слышны в пределах трёх блоков от обоих терминалов, а у VBOT также слышен дисковод.

- Для извлечения энергоячейки нужно подтвердить действие в настройках VBOT, затем нажать Shift + ПКМ по ячейке.

- VBOT и VEOT подводят игрока к клавиатуре и удерживают его на месте во время работы. Со стороны видно, как игрок тянется к клавишам и нажимает их.

- Во время вставки окружающие видят энергоячейку только у гнезда VBOT. Меню открывается у одного игрока за раз. После его выхода терминалом может воспользоваться другой игрок.

- Энергоячейка вставляется прямо у гнезда VBOT. WASD выравнивает ячейку, пробел двигает вперёд, а удары о стенки расходуют заряд. Вставку видно окружающим.

- Энергоячейка Oxide получила объёмную модель и устанавливается в отсек VBOT. Приложение «Бункер» показывает заряд и подключённые модули. Механика холода отключена.

- VEOT использует модель Arsenal с вариантами Tide и Smelter. Меню открывается с клавиатуры, питание управляется одним переключателем.

- VBOT сразу показывает работающий рабочий стол, запоминает открытые окна, выключается после пяти минут бездействия и подсвечивает активную кнопку питания. У терминала может быть только один оператор.

- VBOT приближает точку под курсором без поворота камеры. Над монитором отображается уменьшенная янтарная пиксельная стрелка.

- VBOT использует модель Night по умолчанию. Белый краситель выбирает Polar, фиолетовый выбирает Lab, остальные красители тонируют корпус Night.

- Интерфейс VBOT находится на мониторе блока. Keyboard переводит камеру к экрану, а окружающие видят меню в реальном времени. ON и OFF управляют питанием, Drive принимает и выдаёт диски после подготовки извлечения.

- Плеер VBOT импортирует MP3 с компьютера через FFmpeg. Звук сохраняется в мире сервера и передаётся игрокам поблизости.

- VPFT показывает историю попыток взлома и отдельно отмечает цифры на месте и не на месте. Подтверждённое подключение позволяет пригласить игрока в группу напрямую. Иконки терминалов рисуются квадратными пикселями.

- При входе игрок выбирает уникальное игровое имя и возраст. Администратор снова открывает форму имени командой `/raididentity rename <игрок>`.

- В VPFT доступны сведения о высадке, личное дело, радио, память, пять прошивок и подключения к VBOT и соседним игрокам.

- VPFT стал уже, окна приложений уменьшены, надпись VANT по центру. В VPFT, VBOT и VEOT фон размывается за интерфейсом.

- При подключении VPFT появляется чёрный объёмный провод толщиной в один пиксель. Провод крепится к терминалу или модели игрока и виден окружающим.

- Кнопки VPFT, VBOT и VEOT используют один стиль и подстраиваются под длину подписей.

- Один тип CD хранит файлы. При записи на диск или установке прошивки исходный файл исчезает с рабочего стола только после успешного переноса.

- В папку подключённого VPFT можно перетащить прошивки и файлы. После переноса они отображаются в разделах прошивок, записей или музыки.

- Плееры VBOT и VPFT поддерживают плейлисты и перемотку. Кастомные записи используют звуковые события из ресурс-пака.

- Приложения VPFT открываются нажатием на иконки. Иконки и окна можно перемещать мышью. Интерфейсы VBOT и VEOT стали компактнее и сохраняют расположение окон при повторном открытии в рамках того же подключения.

# Raid:Stormfall 0.17.26

## English

- VBOT requires UES signal calibration and 15 seconds of stabilization before dispatch. Nearby players in the departure area land together at the selected location.

- The VBOT departure area defaults to 3 × 3 × 3. Its settings allow up to 11 × 11 × 8 and an optional outline that stays visible when the terminal is outside the camera view.

- Narrowed the VBOT and VEOT desktops. VEOT can no longer be broken in Survival.

- Retired blocks, their commands and recipes are disabled. Existing worlds retain their block IDs. The PDA is temporarily unavailable.

## Русский

- Перед отправлением через VBOT нужно откалибровать сигнал UES и дождаться 15 секунд стабилизации. Игроки из зоны отправления высаживаются рядом на выбранной локации.

- Зона VBOT по умолчанию имеет размер 3 × 3 × 3. В настройках можно увеличить её до 11 × 11 × 8 и включить контур, который остаётся видимым, когда терминал выходит из кадра.

- Рабочие столы VBOT и VEOT стали уже. Лифт VEOT нельзя сломать в выживании.

- Старые блоки, их команды и рецепты отключены. Идентификаторы блоков сохранены для старых миров. КПК временно недоступен.

# Raid:Stormfall 0.17.25

## English

- VBOT has a fixed desktop, column sorting from the upper left, themed text editors and VANT branding in the wallpaper. App windows can still maximize within the desktop.

- Added the VEOT group evacuation lift with UESC destination lookup, waveform calibration, a 15-second stabilization period, and a timed confirmation window.

- VEOT has a public codes document with a creative-protected section. Creative settings control timing, the evacuation area, naming, breakdowns, repair, the terminal directory and activity history.

## Русский

- Рабочий стол VBOT фиксирован. Иконки сортируются колонками из верхнего левого угла, текстовые файлы оформлены в цветах интерфейса, на обои возвращена надпись VANT. Окна можно развернуть в пределах рабочего стола.

- Добавлен лифт VEOT для групповой эвакуации по кодам UESC. Перед вызовом нужно откалибровать волну и выждать 15 секунд стабилизации. По прибытии доступно подтверждение отправки.

- В VEOT есть общий документ с разделом, который редактируется только в креативе. В креативе также доступны настройка таймеров, зоны, названия, поломки, ремонт, список терминалов и журнал.

# Raid:Stormfall 0.17.24

## English

- Renamed the computer VBOT. Its amber desktop now keeps a consistent proportion across GUI Scale settings. App windows resize, maximize and restore. F10 toggles fullscreen desktop.

- Protected apps ask for their password again after closing. Settings now offer icon density and a per-block activity log. A read-only system file shows the block's permanent UESC code.

- Paint supports 16×16, 32×32, 64×64, 16×8, 32×16 and 64×32 canvases. The new Raid:Stormfall creative tab lists all mod items in six sections.

## Русский

- Компьютер переименован в VBOT. Размер янтарного рабочего стола больше не зависит от масштаба GUI. Окна можно менять в размере, разворачивать и восстанавливать. F10 переключает полноэкранный режим.

- Защищённые приложения снова запрашивают пароль после закрытия. В настройках появились плотность иконок и журнал блока. Неудаляемый системный файл содержит постоянный код UESC.

- В Пейнте доступны сетки 16×16, 32×32, 64×64, 16×8, 32×16 и 64×32. В новой вкладке креатива Raid:Stormfall все предметы мода разложены по шести отсекам.

# Raid:Stormfall 0.17.23

## English

- VANT has a per-block desktop, files, passwords, credits, terrain data, and order queue. The first computer opened after updating imports the previous shared VANT data.

- Added desktop settings, app context menus, folders, text files, a disc viewer, Paint, and Trash with confirmation.

- Use /raidvant credits, /raidvant deliver, and /raidvant unlock while looking at a VANT block. Release notices now go to the two retained Discord destinations.

## Русский

- Рабочий стол, файлы, пароли, кредиты, данные местности и заказы теперь хранятся в конкретном блоке VANT. Первый открытый после обновления компьютер импортирует прежние общие данные VANT.

- Добавлены настройки, меню приложений по ПКМ, папки, текстовые файлы, просмотр дисков, Пейнт и корзина с подтверждением.

- Команды /raidvant credits, /raidvant deliver и /raidvant unlock работают по блоку VANT под прицелом. Уведомления о релизах отправляются в два оставшихся канала Discord.

# Raid:Stormfall 0.17.22

## English

- VANT has square desktop icons, square window corners and separate, non-modal progress and result windows.

- Progress windows can be moved behind other apps or minimized to the task button while the operation continues.

## Русский

- У иконок и рамок окон VANT теперь прямые углы. Окна прогресса и результата открываются без затемнения и блокировки рабочего стола.

- Окно прогресса можно оставить за другим приложением или свернуть в нижнюю панель. Операция продолжится.

# Raid:Stormfall 0.17.21

## English

- Redesigned VANT windows and desktop icons with a single amber icon palette.

- The disk manager reveals contents after a search of one second per inserted disc. Searches, writes and ejections show progress and a separate result dialog.

- Removed the optional VANT HUD. Credits and delivery times appear in the bunker shop.

## Русский

- Обновлены окна и иконки VANT. У всех иконок теперь один янтарный цвет.

- Список дисков открывается после поиска, по секунде на каждый вставленный диск. Поиск, запись и извлечение показывают прогресс и отдельное окно результата.

- Убран HUD VANT. Кредиты и сроки доставки отображаются в магазине бункера.

# Raid:Stormfall 0.17.20

## English

- Reduced the VANT desktop frame and replaced the solid wordmark with centered slanted ASCII lettering. Added amber CRT glow, grain and occasional interference.

## Русский

- Рабочий стол VANT стал немного компактнее, а логотип теперь собран из наклонных строк с ASCII-символами и расположен ближе к центру. Добавлены янтарное свечение, зерно и редкие полосы помех.

# Raid:Stormfall 0.17.19

## English

- Added the experimental VANT workstation with a CRT desktop, draggable windows and icons, and an optional HUD.

- Record data discs to import terrain files and unlock bunker products. Open a terrain file or enter its path in Departures to deploy.

- Credit CDs can store up to 10,000 credits each. Move credits from your VANT wallet or between inserted discs. Bunker orders arrive in 3–15 minutes.

- Admin commands: /raidvant disks, /raidvant give, /raidvant credits <amount>, and /raidvant deliver.

## Русский

- Добавлен экспериментальный компьютер VANT. Окна и иконки можно двигать мышью. HUD компьютера включается отдельно.

- Диски данных добавляют файлы местности и открывают товары бункера. Для высадки выбери файл или введи его путь в «Отправлениях».

- Кредитные CD вмещают до 10 000 кредитов. Пополняй их с кошелька VANT или переводи деньги между вставленными дисками. Заказы доставляются за 3–15 минут.

- Команды администратора /raidvant disks, /raidvant give, /raidvant credits <сумма> и /raidvant deliver.

# Raid:Stormfall 0.17.18

## English

- Ore scanner cleanups have fewer sweeps, accept a one-step tuning difference, and mark aligned controls in green.

- All 30 crate variants now have editable loot profiles. The editor has a numbered profile picker.

- Lasting toxin symptoms are more frequent and stronger. Coughing causes severe slowness, weakness and mining fatigue.

- Use /raidveins list, /raidveins add <block>, /raidveins remove <block> and /raidveins reset to manage the ore palette for newly generated bunker chunks.

- Click or pull the breaker after taking three readings on a faulty branch in the electrical repair puzzle. The meter has enough charge for three readings on all six branches.

## Русский

- В сканере руд меньше волн на очистку. Допускается погрешность в одно деление, подходящие настройки подсвечиваются зелёным.

- У всех 30 видов ящиков теперь есть редактируемые профили лута. В редакторе появилась сетка выбора профилей.

- Побочные эффекты токсинов стали чаще и сильнее. Кашель накладывает сильное замедление, слабость и усталость от добычи.

- Команды /raidveins list, /raidveins add <блок>, /raidveins remove <блок> и /raidveins reset управляют составом жил для новых чанков бункера.

- В мини игре ремонта после трёх замеров рычаг неисправной ветви можно нажать или потянуть вниз. Заряда прибора хватает на три замера всех шести ветвей.

# Raid:Stormfall 0.17.17

## English

- Zone wands now use your position when you click into open air. Use `/raidzone pos1 [x y z]` and `/raidzone pos2 [x y z]` to set corners anywhere in the current dimension without loading their chunks.

- The zone editor can fill either corner from your current position, preview typed coordinates, and show the selection dimensions. New missile zones stay selected after saving. Missile zones support up to 10,000 blocks along each horizontal axis.

## Русский

- Если кликнуть палочкой в воздух, точка ставится в позиции игрока. Команды `/raidzone pos1 [x y z]` и `/raidzone pos2 [x y z]` задают точки в текущем измерении без загрузки чанков.

- В редакторе можно поставить любую точку под собой, показать контур по введённым координатам и увидеть размер выделения. Новая ракетная зона остаётся выбранной после сохранения. Ракетные зоны поддерживают до 10 000 блоков по каждой горизонтальной оси.

# Raid:Stormfall 0.17.16

## English

- Toxin symptoms are more frequent and more severe. Neuropathy now affects mouse input.

- Sneak and right-click a downed player to loot their gear.

- Ore scanning takes one hour of active scanning and includes 15 signal cleanups. Newly generated veins no longer contain ancient debris.

- Laboratory minigames are harder. Each preparation costs 15 energy, takes five minutes to synthesize, and starts a one-hour cooldown when it finishes.

- The bunker console can list and highlight faults, queue remote repairs using kits from your inventory, and save repair groups. Enter `help repair` for commands.

- Crates now have 30 block variants. The profile editor supports navigation, duplication, access rules, and restocking settings. Crates can be opened outside raids in the Overworld by default.

## Русский

- Приступы стали чаще и тяжелее. Нейропатия теперь влияет на ввод мыши.

- Игрока в нокауте можно обыскать через Shift + ПКМ.

- Поиск жилы занимает час активного сканирования с 15 очистками сигнала. В новых жилах нет древних обломков.

- Мини-игры лаборатории усложнены. Синтез стоит 15 энергии, занимает пять минут и по завершении запускает часовой откат.

- Через консоль бункера можно посмотреть и подсветить поломки, поставить удалённый ремонт в очередь и сохранить группы устройств. Ремнаборы расходуются из инвентаря. Список команд доступен через `help repair`.

- У ящиков 30 вариантов блока. В редакторе можно переходить к профилям, копировать их и менять условия доступа и пополнения добычи. По умолчанию ящики открываются вне рейда в Overworld.

# Raid:Stormfall 0.17.15

## English

- Brief client lag no longer resets a revive in progress. Releasing right-click resumes the knockout countdown immediately.

## Русский

- Короткая задержка клиента больше не сбрасывает поднятие игрока из нокаута. Отпускание ПКМ сразу возобновляет отсчёт.

# Raid:Stormfall 0.17.14

## English

- Track veins with a live compass, estimated distance, and elevation difference.
- Players are knocked out at two hearts. The revive window lasts 120 seconds. Holding right-click for the 30-second revive pauses it.
- Added five persistent toxin aftereffects and a laboratory for antidotes and a makeshift inhibitor. Medical debug commands appear in the admin menu.

## Русский

- Жилы можно отслеживать по живому компасу, примерному расстоянию и перепаду высоты.

- Нокаут при двух сердцах. На поднятие есть 120 секунд, удержание ПКМ 30 секунд приостанавливает отсчёт.

- Пять постоянных последствий токсинов, лаборатория с антидотами и кустарным ингибитором. В админском меню появились команды медицины.

# Raid:Stormfall 0.17.13

## English

- Newly generated bunker chunks omit sculk and ordinary ore generation. Rare large veins include equal quotas of vanilla and modded ores.
- The terminal shop sells a high-voltage ore scanner for 50,000. A search consumes one energy cell, requires 20 minutes of active scanning, and pauses for three signal cleanups.
- The scanner seeks undiscovered veins. The bunker console's `veins` command lists approximate bearings, elevation differences, and distances.

## Русский

- В новых чанках бункеров скалк и обычная генерация руд отключены. Руды из Minecraft и установленных модов встречаются в редких крупных жилах с равными квотами по типам.

- В магазине терминала появился высоковольтный сканер руд за 50 000. Поиск расходует одну ячейку, длится 20 минут активного сканирования и останавливается для трёх очисток сигнала.

- Сканер ищет только неизвестные жилы. Команда veins в консоли управления бункером выводит журнал с примерными направлениями, перепадом высоты и расстоянием.

# Raid:Stormfall 0.17.12

## English

- Rare Flooded Halls generate in new bunker-dimension chunks. They are about a kilometre wide with a flat stone floor, a single layer of water, a 200-block ceiling, and occasional stone columns. `/raidbunkercavern` reports the nearest hall.

## Русский

- В новых чанках бункерного измерения редко образуются Затопленные залы шириной около километра. Каждый зал имеет ровное каменное дно, один слой воды, высоту 200 блоков и редкие каменные колонны. Команда /raidbunkercavern показывает координаты ближайшего зала.

# Raid:Stormfall 0.17.11

## English

- Missile-zone boundaries use saturated red dashes with angled ends and dark edges. Adjacent edges join on flat terrain, and short strips connect small changes in elevation.

## Русский

- Пунктир ракетных зон получил насыщенный красный цвет, скошенные концы и темную окантовку. На ровной поверхности два края объединяются, а небольшие перепады высоты соединяются короткой полоской на боковой грани блока.

# Raid:Stormfall 0.17.10

## English

- Added wands for barrier, map, missile, and toxin zones, plus a debug wand that displays nearby zone outlines. Use `/raidzone kit`.
- Select an existing zone in the editor, change its corners, and save. Editing a map preserves its ID and markers and starts a rescan.
- Active missile zones show red dashed boundaries on the block surface without requiring a wand.

## Русский

- Палочки для зон барьера, карты, ракетного обстрела и токсинов. Отдельная палочка отладки показывает контуры всех близких зон. Выдача: /raidzone kit.

- В редакторе можно выбрать существующую зону, поменять точки и сохранить параметры. Правка карты сохраняет её ID и метки и запускает повторное сканирование.

- Красный пунктир активных ракетных зон рисуется на поверхности блоков и виден без палочки.

# Raid:Stormfall 0.17.9

## English

- Blocks can conceal wiring while keeping the circuit connected. Removing the cover reveals the cable.
- Added an unpowered manual recycler mode with half the payout. Locker-protected slots are highlighted in inventories and the hotbar.

## Русский

- Проводку можно скрыть под блоками без разрыва цепи. При снятии блока кабель снова виден.

- В переработчике появился ручной режим без питания с половиной выплаты. Защищённые локером слоты подсвечиваются в инвентарях и хотбаре.

# Raid:Stormfall 0.17.8

## English

- Repairs track tool movement between checkpoints even when mouse events are sparse. Soldering allows more time and displays tip heat. Tools have distinct silhouettes, and leaving the work path prompts an on-screen hint.

## Русский

- Ремонт учитывает движение инструмента между отметками даже при редких событиях мыши. Пайка даёт больше времени на ведение инструмента и показывает нагрев наконечника. Отдельные инструменты получили различимые формы, а уход с дорожки даёт подсказку.

# Raid:Stormfall 0.17.7

## English

- Move tools through checkpoints to cut, solder, apply paste, and splice. Drag spare contacts from the tray and isolate electrical branches with a lever.
- Repair games have shorter time limits. Power cells enter along the upper guide, and striking the socket walls reduces charge.
- The bunker console adds cell and network summaries, device coordinates, line controls, mode comparison, and log filtering.

## Русский

- Резка, пайка, нанесение пасты и сращивание проходят движением инструмента по контрольным точкам. Запасные контакты переносятся из лотка, ветви отключаются рычагом.

- Сокращено время игр ремонта. Ячейки входят в гнёзда по верхней направляющей, а касание стенок отнимает заряд.

- Консоль получила сводку по ячейкам и сети, координаты устройств, управление линиями, сравнение режимов и фильтр журнала.

# Raid:Stormfall 0.17.6

## English

- The pouch, larger power cells, and insertion sockets match the translucent terminal interface. Active guides use the interface profile colour.

## Русский

- Подсумок, крупные энергоячейки и гнёзда установки приведены к полупрозрачному оформлению терминалов. Активные направляющие используют цвет профиля интерфейса.

# Raid:Stormfall 0.17.5

## English

- Power cells have a larger texture for the insertion game and sit in a fabric pouch. Added contact guides, a seating animation, and audio feedback.

## Русский

- Ячейки получили крупную текстуру для игры установки и отображаются в тканевом подсумке. Добавлены направляющие с контактами, анимация фиксации и звуковая обратная связь.

# Raid:Stormfall 0.17.4

## English

- Repair games have timers, stricter clamping and soldering tolerances, eight patch types, two fibre-optic lines, and worn-contact replacement.
- The terminal accepts up to four cells through guides. Rough handling reduces charge. Its menu displays cell count and charge.
- The interface configurator supports button labels, panel colour, borders, shading, and alignment. The power controller shows system totals and switches the energy-saving mode.

## Русский

- Для игр ремонта добавлены таймеры, более строгая точность зажима и пайки, восемь типов заплаток, две линии оптоволокна и замена изношенных контактов.

- Терминал принимает до четырёх энергоячеек через направляющие. Грубая вставка уменьшает заряд. В меню терминала показываются только количество и заряд.

- Настройщик интерфейса поддерживает подписи кнопок терминала, цвет панели, рамку, затемнение и выравнивание. Контроллер энергосбережения показывает общие показатели и переключает режим экономии.

# Raid:Stormfall 0.17.3

## English

- The four repair games use diagrams, instruments, and animations in the translucent terminal style.
- Press patches down after placing them. The light pulse follows the path wired by the player. The meter has a movable probe and replaceable fuse. Brush individual spots to remove corrosion.

## Русский

- Схемы, приборы и анимации четырёх игр ремонта оформлены в полупрозрачном стиле терминалов.

- Заплаты нужно прижимать после установки. Световой импульс проходит по фактическому маршруту. У измерителя появился переносимый щуп и заменяемый предохранитель. Коррозия очищается движениями щётки по отдельным пятнам.

# Raid:Stormfall 0.17.2

## English

- Issue passes using the PIR code from PDA settings. The code is available without the group module.
- The bunker console displays command and response history. Arrow keys recall previous commands, and `help` lists the new actions.
- The four repair games have separate interactive layouts for patching, fibre routing, voltage measurement, and circuit-board cleaning.

## Русский

- Пропуска выдаются по коду PIR из настроек КПК. Код доступен и без группового модуля.

- В консоли бункера появился журнал ввода и ответов. Стрелки возвращают предыдущие команды, а help показывает новые действия.

- Четыре игры ремонта получили отдельные интерактивные схемы: заплаты, маршрутизация световода, замеры напряжения и очистка платы.

# Raid:Stormfall 0.17.1

## English

- Added a command line to Bunker Management and separate screens for interface settings, passes, energy, and loadouts.
- Fixed background blur covering menu text and borders.
- The admin menu has categories, subcategories, and command descriptions. Coordinate fields can use the player's position or the targeted block.

## Русский

- Командная строка у управления бункером. Для настройки интерфейса, пропусков, энергии и комплекта добавлены отдельные экраны.

- Исправлено размытие поверх текста и рамки меню.

- В админском меню появились категории, подразделы и описания команд. Координаты вводятся в отдельных полях и заполняются по позиции игрока или блоку под прицелом.

# Raid:Stormfall 0.17.0

## English

- Added bunker modules for interface settings, passes, power monitoring, loadouts, and device control. The power controller and management console use high-voltage wiring.
- Players can use up to three lockers. Selected slots are highlighted in inventories and the hotbar.
- Added module breakdowns, repair kits, and four repair tasks. The admin menu can simulate breakdowns, energy consumption, and repair practice.

## Русский

- Модули бункера для настройки интерфейса, пропусков, контроля питания, сборки комплекта и управления устройствами. Контроллер питания и консоль управления используют высоковольтную линию.

- До трёх локеров на игрока и подсветка выбранных слотов в инвентаре и хотбаре.

- Поломки модулей, ремнабор и четыре задачи ремонта. В админском меню есть команды проверки поломки, расхода заряда и тренировки ремонта.

# Raid:Stormfall 0.16.31

- Выбор высадки обновляется без списания CD, если открытый список устарел после изменения каталога локаций.

# Raid:Stormfall 0.16.30

- Кредиты и CD хранятся и расходуются отдельно. Переработчик выдаёт кредитные чипы.

- В терминале появился раздел «Зоны» для покупки постоянного доступа за кредиты.

- В редакторе для каждой локации задаются цена открытия и цена перехода. Высадка в купленные платные зоны оплачивается CD.

# Raid:Stormfall 0.16.29

- Накопители данных, баланс терминала, оплата локаций и заказы с данными.

- Переработчик из двух блоков со средним напряжением и расходом 1 заряда за стак. Добавлен магазин улучшений бункера.

- Ванильное оформление очереди, единая колонка уведомлений, исправлен выбор слота локера.

# Raid:Stormfall 0.16.28

- Кнопка очереди в инвентаре и на верстаках открывает список заданий с временем и состоянием.

- Отмена отдельного задания возвращает его ингредиенты, не прерывая остальную очередь.

# Raid:Stormfall 0.16.27

- Проводка без выступов на прямых участках, поддержка скрытой прокладки под блоками и отдельное напряжение для каждого модуля.

- Локер сохраняет одну вещь из выбранного слота за 5 единиц прочности.

- Крафт с очередью, три типа верстаков и ускоренный режим.

- Небо полностью закрыто во время бурь, токсины растут медленнее. Инвентарь сохраняет яркость при затмении.

# Raid:Stormfall 0.16.26

- Три вида проводки для пола, стен и потолка. На одной поверхности могут идти сразу три кабеля.

- Терминал с энергоячейкой питает подключённые обогреватели. Каждый обогревает в радиусе 15 блоков и добавляет расход 1 прочности за две минуты.

- На проводку можно ставить блоки, сохраняя кабель и его соединения.

# Raid:Stormfall 0.16.25

- Затмение плавно гасит солнечный диск и проявляет корону. Яркость неба и мира меняется вместе с переходом.

# Raid:Stormfall 0.16.24

- Сетка спутников 31×17, рисование перетаскиванием, 128 именованных пресетов с командами сохранения и применения.

- События Overworld: затмение, серая буря и токсичная буря.

# Raid:Stormfall 0.16.23

- Исправлена отрисовка блоков при активном сканере: слой спутников сохраняет запись глубины для геометрии мира.

# Raid:Stormfall 0.16.22

- Спутники в ночных формациях стали немного меньше и тусклее.

# Raid:Stormfall 0.16.21

- Спутник сканера поднят над краями стены и стал заметнее.

- Вспышка звезды при пуске видна выше ракеты, даже когда траектория направлена почти вертикально.

# Raid:Stormfall 0.16.20

- В ночном небе Overworld появляются движущиеся синие спутники.

- Админское меню /raidsatellites редактирует три формации на сетке 15×9 и сохраняет их для всех игроков сервера.

- У сканера появился спутник в небе. При пуске ракеты в направлении запуска мигает звезда.

# Raid:Stormfall 0.16.19

- Подписи предупреждения о токсичной воде, отсчёта до конца рейда и исключения из группы приведены в соответствие с озвучкой.

# Raid:Stormfall 0.16.18

- Добавлена озвучка всех 21 реплик помощника.

- В настройках КПК появилась громкость, а в архиве — повторное прослушивание.

- Текст реплик использует выбранный цвет КПК.

- Команда /raidstormfall assistant unlockall [player] открывает все реплики.

# Raid:Stormfall — изменения с 0.16.7

Сборки для Minecraft 1.21.1 / NeoForge.

## 0.16.17 — журнал помощника

- В КПК появилась вкладка «Помощник». Она показывает только уже выведенные на экран реплики и счётчик «Найдено / Осталось».

- В каталоге 21 реплика. Каждая отметка времени рейда считается отдельно.

- Архив сохраняется для каждого игрока. Учёт начинается с этой версии.

## 0.16.16 — загрузка и калибровка

- Индикатор загрузки КПК, терминала и лифта помещается в рамку меню. Кнопки и их подписи скрыты, а мир и хотбар вокруг остаются видны.

- Калибровка «Ищейки» длится 2,8 секунды. Метка движется медленнее, область попадания расширена и подсвечивается, когда курсор внутри. Нужно около 0,9 секунды попаданий суммарно.

## 0.16.15 — FM, MP3 и модули КПК

- Сообщения помощника держатся 15 секунд и складываются вверх.

- FM настраивается ползунком или вручную от 29,00 до 299,00. Анонимные сообщения остаются на выбранной частоте.

- Постоянный драйвер «Микрофон с наушником» добавляет голос по FM на одной частоте до 600 блоков. Помехи усиливаются с расстоянием.

- Постоянный усилитель MP3 увеличивает радиус слышимости вместе с громкостью, до 32 блоков.

- Перехватчик замечает FM сигналы в радиусе 120 блоков. Точная частота раскрывается после подбора пароля из трёх символов.

- Группы поддерживают приглашения по коду, лидера, передачу лидерства и исключение участников. Союзники подсвечиваются зелёным.

- «Ищейка» заряжается в два этапа. Она находит ближайшего противника в радиусе 32 блоков, помечает его на 3 секунды и записывает следы ещё 10 секунд. Каждый след исчезает через 30 секунд. После применения или трёх ошибок действует часовая блокировка.

- Усилено дальнее свечение ракеты. Контрольный прогон на двух клиентах подтвердил отрисовку ракеты в полёте и получение звука запуска примерно с 1536 блоков.

## 0.16.14 — дальний рендер и руководства

- Стандартный сканер проходит от Y −64 до Y 700. Пресеты с отдельной высотой продолжают её использовать.

- Стена и ракеты рисуются в координатах мира за пределами прорисовки чанков. У стены обновлены светящиеся границы и вертикальные полосы.

- Запуск ракеты слышен всем игрокам в том же измерении.

- Редактор **/raidguides** позволяет создавать, редактировать и удалять руководства, вводить русский и английский тексты и задавать количество руководств при установке драйвера.

- Введено непрозрачное перекрытие на время загрузки. В 0.16.16 его ограничили рамкой меню.

## 0.16.13 — помощник и запуск пресетов

- Пресет сканера можно запустить сразу кнопкой «Запустить» или командой **/raidscanners run "Имя пресета"**.

- Загрузка КПК, терминала и лифта синхронизирована со звуком длительностью около 2,81 секунды.

- Уведомления получили белый текст на тёмной подложке. Таймер опасной зоны выводится над предупреждением.

- Добавлен постоянный драйвер помощника. Русские и английские реплики реагируют на перехваты, лифты, опасные зоны, сканеры, пуски ракет, токсичную воду и время до конца рейда.

## 0.16.12 — загрузка поверх меню

- КПК, терминал и лифт открываются сразу с панелью прогресса. Ввод заблокирован до завершения загрузки.

- На этом этапе задержка составляла 3 секунды для КПК и 4–6 секунд для терминала и лифта. В 0.16.13 её синхронизировали с аудио.

## 0.16.11 — одновременные ракеты и выбор микрофона

- Сканер и запретная зона могут одновременно преследовать нескольких игроков. Ракеты запускаются минимум на 200 блоков выше цели.

- Сканер получил дальний силуэт. В двухклиентском прогоне голубое свечение было видно второму игроку, жёлтая вспышка — с дистанции около 8190 блоков.

- Выбор микрофона появился в настройках КПК.

- Новые бункеры размещаются минимум в 5000 блоках от других. Ранее построенные бункеры остались на своих местах.

- Добавлен звук загрузки интерфейсов из файла robotz-windows-exit.mp3.

## 0.16.10 — голубое свечение

- Подсвечивающая ракета получила голубой контур цели.

- В игре проверены фиксированное и случайное расписания, все четыре типа ракет, блокировка КПК от ЭМИ и оба исхода запретной зоны.

## 0.16.9 — расписание, профили ракет и запретные зоны

- Три отдельных меню: **/raidscanners**, **/raidrockets**, **/raidmissilezone**.

- У сканера настраиваются маршрут, размеры, скорость, расписание или случайное окно и профиль ракеты.

- Добавлены разрывные ракеты с переключателем разрушения блоков, подсвечивающие ракеты, токсинные ракеты и ЭМИ.

- Запретная зона даёт 5 секунд на выход. Если остаться, ракета преследует цель сквозь блоки.

- Снято ограничение дальности для жёлтой вспышки в том же измерении.

## 0.16.8 — обнаружение сканером

- После обнаружения цель подсвечивается синим 15 секунд, затем вылетает ракета.

- Укрытие толщиной от трёх блоков защищает, если закрывает голову и корпус со стороны сканера.

- Добавлена жёлтая вспышка в направлении взрыва для наблюдателей от 64 блоков. В 0.16.9 этот предел убрали.

## 0.16.7 — карты, группы локаций и токсины

- Снято ограничение размера карты КПК. Для больших областей обзор строится по уже сгенерированным чанкам.

- В редактор локаций добавлены группы и выбор места высадки внутри группы.

- Команда **/raidtoxin water** позволяет настраивать скорость накопления токсинов в воде, отключать её или возвращать значение по умолчанию.
