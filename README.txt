NAIT (Найт) — Minecraft Forge 1.18.2
=================================

Сборка на Windows с JDK 17: .\gradlew.bat assemble
Установите JAR из build/libs в папку mods клиента Forge 1.18.2.

WaifuBot подключается к серверу из отдельного репозитория N.AI.T.
Установите Node.js 22.13+ и запустите .\start.ps1 из корня N.AI.T.
Настройки поставщика и протокол подключения описаны в README репозитория N.AI.T.

Нажмите K в мире. В настройках NAIT оставьте адрес http://127.0.0.1:3210/v1
или укажите свой адрес сервера NAIT, затем выберите модель через список
или введите её идентификатор. Адрес и ключ поставщика модели теперь
настраиваются на сервере NAIT. Имена и системные промпты из предыдущей
версии сохраняются, кроме старых значений по умолчанию.

Напишите «Найт, привет» в обычный игровой чат. Собственное обращение
получит личный ответ, обращения других игроков получат ответ в общем
чате вида «[Найт] Ник, …». Вопросы идут по очереди, по одному. Количество
ожидающих вопросов видно под K. Как только 64 вопроса ждут ответа,
новые обращения можно отправить после освобождения места.

«Настройки» → «Реакция на чат» содержит дополнительные слова вызова,
переключатель автоответов, уведомления и озвучку. Личное уведомление
показывается 8 секунд. Полный ответ остаётся в истории под K до выхода
из мира. «Озвучивать ответы NAIT» использует синтез речи Minecraft
отдельно от общего диктора. «Ответить в чат» в окне K публикует ответ
от имени игрока.

Найт может сверить онлайн по списку Tab. В личной беседе она видит
координаты, прицел, загруженные блоки и недавние действия игроков рядом.
На базе введи `/nait mark Склад` рядом со складом, чтобы Найт запомнила
его название и координаты. `/nait unmark Склад` удаляет точку. Такие
точки сохраняются между заходами в тот же мир или сервер. Для дальних
мест Найт знает сохранённую точку, но не состояние незагруженных чанков.

Мод передаёт серверу NAIT вопрос и запрошенные игровые данные. Рецепты
берутся из данных клиента. Сервер N.AI.T соединяется с моделью и хранит
историю и заметки в памяти профиля.

Source installation information for modders
-------------------------------------------
This code follows the Minecraft Forge installation methodology. It will apply
some small patches to the vanilla MCP source code, giving you and it access 
to some of the data and functions you need to build a successful mod.

Note also that the patches are built against "un-renamed" MCP source code (aka
SRG Names) - this means that you will not be able to read them directly against
normal code.

Setup Process:
==============================

Step 1: Open your command-line and browse to the folder where you extracted the zip file.

Step 2: You're left with a choice.
If you prefer to use Eclipse:
1. Run the following command: `./gradlew genEclipseRuns`
2. Open Eclipse, Import > Existing Gradle Project > Select Folder 
   or run `gradlew eclipse` to generate the project.

If you prefer to use IntelliJ:
1. Open IDEA, and import project.
2. Select your build.gradle file and have it import.
3. Run the following command: `./gradlew genIntellijRuns`
4. Refresh the Gradle Project in IDEA if required.

If at any point you are missing libraries in your IDE, or you've run into problems you can 
run `gradlew --refresh-dependencies` to refresh the local cache. `gradlew clean` to reset everything 
{this does not affect your code} and then start the process again.

Mapping Names:
=============================
By default, the MDK is configured to use the official mapping names from Mojang for methods and fields 
in the Minecraft codebase. These names are covered by a specific license. All modders should be aware of this
license, if you do not agree with it you can change your mapping names to other crowdsourced names in your 
build.gradle. For the latest license text, refer to the mapping file itself, or the reference copy here:
https://github.com/MinecraftForge/MCPConfig/blob/master/Mojang.md

Additional Resources: 
=========================
Community Documentation: https://docs.minecraftforge.net/en/1.18.x/gettingstarted/
LexManos' Install Video: https://youtu.be/8VEdtQLuLO0
Forge Forums: https://forums.minecraftforge.net/
Forge Discord: https://discord.minecraftforge.net/
