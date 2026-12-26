package org.velamessages.app.data

/**
 * Curated emoji picker categories. [RECENT] dynamically reflects the user's recently used emojis.
 */
enum class EmojiCategory(val label: String, val iconEmoji: String) {
    RECENT("Recent", "🕘"),
    SMILEYS("Smileys", "😀"),
    GESTURES("Gestures", "👍"),
    HEARTS("Hearts", "❤️"),
    ANIMALS("Animals", "🐶"),
    FOOD("Food", "🍕"),
    TRAVEL("Travel", "✈️"),
    ACTIVITIES("Activities", "🎉"),
    OBJECTS("Objects", "💡")
}

data class EmojiEntry(
    val emoji: String,
    val name: String,
    val keywords: String,
    val category: EmojiCategory
)

object EmojiCatalog {

    val defaultRecentEmojis: List<String> = listOf(
        "❤️", "👍", "👎", "😂", "😮", "😢", "🔥", "🎉",
        "🙏", "😍", "💯", "✨", "🚀", "🙌", "🤔", "👏"
    )

    val entries: List<EmojiEntry> = buildList {
        fun addAll(category: EmojiCategory, items: List<Triple<String, String, String>>) {
            items.forEach { (emoji, name, keywords) ->
                add(EmojiEntry(emoji = emoji, name = name, keywords = keywords, category = category))
            }
        }

        // --------------------------------------------------------------------
        // SMILEYS & EMOTION
        // --------------------------------------------------------------------
        addAll(
            EmojiCategory.SMILEYS,
            listOf(
                Triple("😀", "Grinning Face", "smile happy grin joy"),
                Triple("😃", "Grinning Big Eyes", "smile happy joy excited"),
                Triple("😄", "Grinning Smiling Eyes", "smile happy laugh pleased"),
                Triple("😁", "Beaming Face", "smile grin happy teeth"),
                Triple("😆", "Grinning Squinting", "laugh haha lol happy"),
                Triple("😅", "Grinning Sweat", "relief nervous laugh phew"),
                Triple("🤣", "Rolling Laughing", "rofl lol lmao crying laughing"),
                Triple("😂", "Tears of Joy", "laugh lol crying happy funny"),
                Triple("🙂", "Slightly Smiling", "smile gentle calm ok"),
                Triple("🙃", "Upside Down Face", "sarcasm silly playful ironic"),
                Triple("🫠", "Melting Face", "melt embarrassed hot awkward"),
                Triple("😉", "Winking Face", "wink flirt playful joke"),
                Triple("😊", "Smiling Eyes Blush", "happy warm shy cute"),
                Triple("😇", "Smiling Halo", "angel innocent good bless"),
                Triple("🥰", "Smiling With Hearts", "love adore cute blush crush"),
                Triple("😍", "Heart Eyes", "love crush adore obsessed"),
                Triple("🤩", "Star Struck", "amazed wow star excited"),
                Triple("😘", "Face Blowing Kiss", "kiss love flirt mwua"),
                Triple("😗", "Kissing Face", "kiss affection smooch"),
                Triple("😚", "Kissing Closed Eyes", "kiss sweet blush love"),
                Triple("😙", "Kissing Smiling Eyes", "kiss happy affection"),
                Triple("🥲", "Smiling With Tear", "grateful proud emotional touched"),
                Triple("😋", "Savoring Food", "yum delicious tasty tongue"),
                Triple("😛", "Face With Tongue", "silly playful tease"),
                Triple("😜", "Winking Tongue", "crazy silly joke wink"),
                Triple("🤪", "Zany Face", "goofy wild wacky silly"),
                Triple("😝", "Squinting Tongue", "bleh silly playful fun"),
                Triple("🤑", "Money Mouth Face", "rich cash dollar payday"),
                Triple("🤗", "Hugging Face", "hug warm embrace care"),
                Triple("🤭", "Hand Over Mouth", "oops giggle secret shy"),
                Triple("🫢", "Eyes Open Hand Over Mouth", "gasp shocked surprise oops"),
                Triple("🫣", "Peeking Eye", "peek shy scared curious"),
                Triple("🤫", "Shushing Face", "quiet shh secret hush"),
                Triple("🤔", "Thinking Face", "think hmm wonder curious"),
                Triple("🫡", "Saluting Face", "salute respect yes sir"),
                Triple("🤐", "Zipper Mouth Face", "secret mute quiet zip"),
                Triple("🤨", "Raised Eyebrow", "skeptical doubt sus really"),
                Triple("😐", "Neutral Face", "meh blank deadpan"),
                Triple("😑", "Expressionless Face", "blank unimpressed meh"),
                Triple("😶", "Face Without Mouth", "speechless silent blank"),
                Triple("🫥", "Dotted Line Face", "invisible disappear awkward"),
                Triple("😏", "Smirking Face", "smirk sly confident flirt"),
                Triple("😒", "Unamused Face", "annoyed sideeye bored meh"),
                Triple("🙄", "Rolling Eyes", "eyeroll whatever annoyed sigh"),
                Triple("😬", "Grimacing Face", "awkward cringe yikes ooh"),
                Triple("😮‍💨", "Exhaling Face", "sigh relief tired phew"),
                Triple("🤥", "Lying Face", "lie pinocchio fib"),
                Triple("😌", "Relieved Face", "calm peace relaxed serene"),
                Triple("😔", "Pensive Face", "sad thoughtful down sorry"),
                Triple("😪", "Sleepy Face", "tired sleepy nap drowsy"),
                Triple("🤤", "Drooling Face", "drool hungry yum crave"),
                Triple("😴", "Sleeping Face", "sleep zzz tired nap bedtime"),
                Triple("😷", "Medical Mask", "sick mask covid health"),
                Triple("🤒", "Thermometer Face", "sick fever ill cold"),
                Triple("🤕", "Head Bandage", "hurt injured ouch pain"),
                Triple("🤢", "Nauseated Face", "sick gross ew green"),
                Triple("🤮", "Vomiting Face", "puke sick gross barf"),
                Triple("🤧", "Sneezing Face", "sneeze cold allergy tissue"),
                Triple("🥵", "Hot Face", "heat sweat summer spicy"),
                Triple("🥶", "Cold Face", "freezing winter ice chill"),
                Triple("🥴", "Woozy Face", "dizzy drunk tired tipsy"),
                Triple("😵", "Knockout Face", "dizzy dead shocked"),
                Triple("😵‍💫", "Spiral Eyes", "confused dizzy hypnotic"),
                Triple("🤯", "Exploding Head", "mindblown shocked boom wow"),
                Triple("🤠", "Cowboy Hat Face", "cowboy yeehaw western howdy"),
                Triple("🥳", "Partying Face", "party birthday celebrate hooray"),
                Triple("🥸", "Disguised Face", "incognito disguise mustache glasses"),
                Triple("😎", "Sunglasses Face", "cool chill shades swag"),
                Triple("🤓", "Nerd Face", "smart geek glasses study"),
                Triple("🧐", "Monocle Face", "inspect classy curious hmm"),
                Triple("😕", "Confused Face", "puzzled unsure huh"),
                Triple("🫤", "Diagonal Mouth", "unsure skeptical meh"),
                Triple("😟", "Worried Face", "anxious concern nervous"),
                Triple("🙁", "Slightly Frowning", "sad frown disappointed"),
                Triple("☹️", "Frowning Face", "sad unhappy frown"),
                Triple("😮", "Open Mouth", "wow surprised oh shocked"),
                Triple("😯", "Hushed Face", "quiet surprise oh"),
                Triple("😲", "Astonished Face", "shocked amazed gasp"),
                Triple("😳", "Flushed Face", "blush embarrassed shy shocked"),
                Triple("🥺", "Pleading Face", "please puppy eyes cute beg"),
                Triple("🥹", "Holding Back Tears", "touched emotional grateful awe"),
                Triple("😦", "Frowning Open Mouth", "uhoh worried shock"),
                Triple("😧", "Anguished Face", "distressed worried oh no"),
                Triple("😨", "Fearful Face", "scared fear anxious"),
                Triple("😰", "Anxious Sweat", "nervous panic stress sweat"),
                Triple("😥", "Sad Relieved", "whew disappointed sweat"),
                Triple("😢", "Crying Face", "sad tear cry hurt"),
                Triple("😭", "Loudly Crying", "sob cry sad laugh tears"),
                Triple("😱", "Screaming Fear", "scream omg shock terror"),
                Triple("😖", "Confounded Face", "frustrated ugh stressed"),
                Triple("😣", "Persevering Face", "struggle endure stress"),
                Triple("😞", "Disappointed Face", "sad letdown sorry"),
                Triple("😓", "Downcast Sweat", "tired hardwork stressed"),
                Triple("😩", "Weary Face", "tired groan exhausted"),
                Triple("😫", "Tired Face", "exhausted done frustrated"),
                Triple("🥱", "Yawning Face", "bored sleepy yawn tired"),
                Triple("😤", "Steam From Nose", "proud angry triumph hmph"),
                Triple("😡", "Enraged Face", "angry mad furious red"),
                Triple("😠", "Angry Face", "mad annoyed grumpy"),
                Triple("🤬", "Cursing Face", "swear angry mad bleep"),
                Triple("😈", "Smiling Horns", "devil mischievous naughty"),
                Triple("💀", "Skull", "dead laugh rip skeleton"),
                Triple("☠️", "Skull Crossbones", "danger pirate poison dead"),
                Triple("🤡", "Clown Face", "clown silly joke fool"),
                Triple("👻", "Ghost", "boo spooky halloween cute"),
                Triple("👽", "Alien", "ufo space extraterrestrial"),
                Triple("🤖", "Robot", "ai bot tech machine"),
                Triple("💩", "Pile of Poo", "poop funny crap joke")
            )
        )

        // --------------------------------------------------------------------
        // GESTURES & PEOPLE
        // --------------------------------------------------------------------
        addAll(
            EmojiCategory.GESTURES,
            listOf(
                Triple("👍", "Thumbs Up", "like yes agree ok approve good"),
                Triple("👎", "Thumbs Down", "dislike no bad nope disagree"),
                Triple("👋", "Waving Hand", "hi hello bye wave hey"),
                Triple("🤚", "Raised Back Hand", "stop hand wave"),
                Triple("🖐️", "Hand Fingers Splayed", "five highfive stop wave"),
                Triple("✋", "Raised Hand", "stop hi five halt"),
                Triple("🖖", "Vulcan Salute", "spock startrek live long"),
                Triple("🫱", "Rightwards Hand", "reach offer shake"),
                Triple("🫲", "Leftwards Hand", "reach offer shake"),
                Triple("👌", "OK Hand", "ok perfect nice gotcha"),
                Triple("🤌", "Pinched Fingers", "italian chef kiss what"),
                Triple("🤏", "Pinching Hand", "small tiny little bit"),
                Triple("✌️", "Victory Hand", "peace two chill win"),
                Triple("🤞", "Crossed Fingers", "luck hope wish fingers"),
                Triple("🫰", "Hand Index Thumb Crossed", "money snap love heart"),
                Triple("🤟", "Love You Gesture", "ily rock love hand"),
                Triple("🤘", "Sign of Horns", "rock metal concert awesome"),
                Triple("🤙", "Call Me Hand", "call shaka hangloose phone"),
                Triple("👈", "Pointing Left", "left back look this"),
                Triple("👉", "Pointing Right", "right next look this"),
                Triple("👆", "Pointing Up", "up above look this"),
                Triple("👇", "Pointing Down", "down below look this"),
                Triple("☝️", "Index Pointing Up", "one wait idea point"),
                Triple("🫵", "Pointing At You", "you pointing"),
                Triple("✊", "Raised Fist", "power fight solidarity bump"),
                Triple("👊", "Oncoming Fist", "fistbump punch bro"),
                Triple("🤛", "Left Facing Fist", "fistbump pound"),
                Triple("🤜", "Right Facing Fist", "fistbump pound"),
                Triple("👏", "Clapping Hands", "clap bravo applause congrats"),
                Triple("🙌", "Raising Hands", "yay praise hooray celebrate"),
                Triple("🫶", "Heart Hands", "love support gratitude thank you"),
                Triple("👐", "Open Hands", "hug jazz open"),
                Triple("🤲", "Palms Up Together", "pray offer cup"),
                Triple("🤝", "Handshake", "deal agree thanks welcome"),
                Triple("🙏", "Folded Hands", "please thank you pray thanks"),
                Triple("✍️", "Writing Hand", "write note sign journal"),
                Triple("💪", "Flexed Biceps", "strong muscle gym power workout"),
                Triple("🦾", "Mechanical Arm", "bionic robot strong tech"),
                Triple("👀", "Eyes", "look see watch curious tea"),
                Triple("👁️", "Eye", "see watch vision"),
                Triple("🧠", "Brain", "smart think mind genius"),
                Triple("🫂", "People Hugging", "hug comfort support love"),
                Triple("🙋", "Person Raising Hand", "me question hi volunteer"),
                Triple("🤷", "Person Shrugging", "idk shrug dunno whatever"),
                Triple("🤦", "Person Facepalming", "facepalm doh mistake smh"),
                Triple("💃", "Woman Dancing", "dance party salsa fun"),
                Triple("🕺", "Man Dancing", "dance party disco fun"),
                Triple("👨‍👩‍👧‍👦", "Family", "family parents kids love home"),
                Triple("👩🏽‍💻", "Technologist", "coder developer laptop work tech"),
                Triple("🏃", "Person Running", "run hurry exercise fitness")
            )
        )

        // --------------------------------------------------------------------
        // HEARTS & SYMBOLS
        // --------------------------------------------------------------------
        addAll(
            EmojiCategory.HEARTS,
            listOf(
                Triple("❤️", "Red Heart", "love heart adore like"),
                Triple("🩷", "Pink Heart", "love cute sweet pink"),
                Triple("🧡", "Orange Heart", "love warm autumn orange"),
                Triple("💛", "Yellow Heart", "love friend happy yellow"),
                Triple("💚", "Green Heart", "love nature green eco"),
                Triple("💙", "Blue Heart", "love trust calm blue"),
                Triple("🩵", "Light Blue Heart", "love sky sweet cyan"),
                Triple("💜", "Purple Heart", "love purple royal"),
                Triple("🤎", "Brown Heart", "love warm brown"),
                Triple("🖤", "Black Heart", "love dark goth black"),
                Triple("🩶", "Grey Heart", "love silver grey neutral"),
                Triple("🤍", "White Heart", "love pure white peace"),
                Triple("💔", "Broken Heart", "sad heartbreak split hurt"),
                Triple("❤️‍🔥", "Heart on Fire", "passion intense love flame"),
                Triple("❤️‍🩹", "Mending Heart", "heal recover better sorry"),
                Triple("❣️", "Heart Exclamation", "love emphasize heart"),
                Triple("💕", "Two Hearts", "love cute affection romance"),
                Triple("💞", "Revolving Hearts", "love romance crush"),
                Triple("💓", "Beating Heart", "love pulse excited heartbeat"),
                Triple("💗", "Growing Heart", "love pink sweet"),
                Triple("💖", "Sparkling Heart", "love sparkle shine"),
                Triple("💘", "Heart With Arrow", "cupid love romance"),
                Triple("💝", "Heart With Ribbon", "gift love valentine"),
                Triple("💟", "Heart Decoration", "love purple square"),
                Triple("💋", "Kiss Mark", "kiss lips lipstick romance"),
                Triple("💯", "Hundred Points", "100 perfect agree real facts"),
                Triple("🔥", "Fire", "lit hot awesome flame burn"),
                Triple("✨", "Sparkles", "magic shiny stars clean glow"),
                Triple("🌟", "Glowing Star", "star shine awesome gold"),
                Triple("⭐", "Star", "star favorite rating gold"),
                Triple("💫", "Dizzy Star", "sparkle shoot star magic"),
                Triple("💥", "Collision", "boom bang explode pow"),
                Triple("⚡", "High Voltage", "lightning fast energy zap power"),
                Triple("☀️", "Sun", "sunny morning bright warm"),
                Triple("🌙", "Crescent Moon", "night sleep moon"),
                Triple("🌈", "Rainbow", "pride color hope weather"),
                Triple("☁️", "Cloud", "weather sky cloud"),
                Triple("❄️", "Snowflake", "cold winter snow frost"),
                Triple("✅", "Check Mark Button", "yes done ok complete check"),
                Triple("❌", "Cross Mark", "no wrong cancel fail x"),
                Triple("❗", "Exclamation Mark", "alert important emphasize"),
                Triple("‼️", "Double Exclamation", "urgent emphasize wow"),
                Triple("❓", "Question Mark", "what question ask huh"),
                Triple("💬", "Speech Balloon", "chat message text talk"),
                Triple("♻️", "Recycling Symbol", "eco green recycle"),
                Triple("➕", "Plus", "add more plus"),
                Triple("🔔", "Bell", "notify alert reminder ring"),
                Triple("🎵", "Musical Note", "music song tune melody"),
                Triple("🎶", "Musical Notes", "music song vibe dance"),
                Triple("♾️", "Infinity", "forever endless always")
            )
        )

        // --------------------------------------------------------------------
        // ANIMALS & NATURE
        // --------------------------------------------------------------------
        addAll(
            EmojiCategory.ANIMALS,
            listOf(
                Triple("🐶", "Dog Face", "puppy dog pet woof cute"),
                Triple("🐱", "Cat Face", "kitty cat pet meow cute"),
                Triple("🐭", "Mouse Face", "mouse rat cute"),
                Triple("🐹", "Hamster", "pet cute rodent"),
                Triple("🐰", "Rabbit Face", "bunny rabbit easter cute"),
                Triple("🦊", "Fox", "fox clever cute wild"),
                Triple("🐻", "Bear", "bear teddy hug wild"),
                Triple("🐼", "Panda", "panda cute bamboo bear"),
                Triple("🐨", "Koala", "koala australia cute bear"),
                Triple("🐯", "Tiger Face", "tiger wild cat roar"),
                Triple("🦁", "Lion", "lion king wild roar"),
                Triple("🐮", "Cow Face", "cow moo farm milk"),
                Triple("🐷", "Pig Face", "pig oink farm cute"),
                Triple("🐸", "Frog", "frog ribbit green pond"),
                Triple("🐵", "Monkey Face", "monkey playful banana"),
                Triple("🙈", "See No Evil", "shy oops monkey hide"),
                Triple("🙉", "Hear No Evil", "monkey ignore quiet"),
                Triple("🙊", "Speak No Evil", "oops secret monkey"),
                Triple("🐔", "Chicken", "bird farm cluck"),
                Triple("🐧", "Penguin", "penguin cold antarctica cute"),
                Triple("🐦", "Bird", "bird tweet fly sky"),
                Triple("🦆", "Duck", "duck quack pond"),
                Triple("🦅", "Eagle", "eagle bird fly freedom"),
                Triple("🦉", "Owl", "owl wise night bird"),
                Triple("🦇", "Bat", "bat night halloween"),
                Triple("🐺", "Wolf", "wolf howl pack wild"),
                Triple("🐴", "Horse Face", "horse ride pony"),
                Triple("🦄", "Unicorn", "unicorn magic rainbow fantasy"),
                Triple("🐝", "Honeybee", "bee buzz honey insect"),
                Triple("🦋", "Butterfly", "butterfly pretty spring wings"),
                Triple("🐢", "Turtle", "turtle slow green shell"),
                Triple("🐍", "Snake", "snake slither reptile"),
                Triple("🦖", "T-Rex", "dinosaur dino rawr"),
                Triple("🐙", "Octopus", "octopus sea ocean tentacles"),
                Triple("🐬", "Dolphin", "dolphin ocean smart swim"),
                Triple("🐳", "Spouting Whale", "whale ocean sea big"),
                Triple("🦈", "Shark", "shark ocean jaws fin"),
                Triple("🐾", "Paw Prints", "paw pet dog cat tracks"),
                Triple("🌸", "Cherry Blossom", "flower spring pink sakura"),
                Triple("🌹", "Rose", "flower love red romance"),
                Triple("🌻", "Sunflower", "flower sun happy yellow"),
                Triple("🌷", "Tulip", "flower spring pink"),
                Triple("🍀", "Four Leaf Clover", "luck irish green"),
                Triple("🌿", "Herb", "plant green leaf nature"),
                Triple("🌴", "Palm Tree", "beach vacation tropical island"),
                Triple("🌵", "Cactus", "desert plant prickly"),
                Triple("🍁", "Maple Leaf", "autumn fall canada leaf"),
                Triple("🌊", "Water Wave", "ocean sea beach surf")
            )
        )

        // --------------------------------------------------------------------
        // FOOD & DRINK
        // --------------------------------------------------------------------
        addAll(
            EmojiCategory.FOOD,
            listOf(
                Triple("🍕", "Pizza", "pizza slice cheese pepperoni food"),
                Triple("🍔", "Hamburger", "burger cheeseburger fastfood lunch"),
                Triple("🍟", "French Fries", "fries potato snack fastfood"),
                Triple("🌭", "Hot Dog", "hotdog sausage bbq"),
                Triple("🌮", "Taco", "taco mexican spicy tuesday"),
                Triple("🌯", "Burrito", "burrito wrap mexican"),
                Triple("🥪", "Sandwich", "sandwich lunch deli bread"),
                Triple("🥗", "Green Salad", "salad healthy veggie bowl"),
                Triple("🍜", "Steaming Bowl", "ramen noodles soup pho"),
                Triple("🍝", "Spaghetti", "pasta italian dinner"),
                Triple("🍣", "Sushi", "sushi japanese fish roll"),
                Triple("🥟", "Dumpling", "dumpling gyoza dimsum"),
                Triple("🍛", "Curry Rice", "curry indian food spice"),
                Triple("🍚", "Cooked Rice", "rice bowl asian food"),
                Triple("🥩", "Cut of Meat", "steak beef grill dinner"),
                Triple("🍗", "Poultry Leg", "chicken drumstick dinner"),
                Triple("🍳", "Cooking", "egg breakfast pan fried"),
                Triple("🥞", "Pancakes", "pancakes breakfast brunch syrup"),
                Triple("🧇", "Waffle", "waffle breakfast sweet"),
                Triple("🥐", "Croissant", "croissant pastry bakery french"),
                Triple("🥯", "Bagel", "bagel breakfast bread"),
                Triple("🍞", "Bread", "bread loaf toast bakery"),
                Triple("🧀", "Cheese Wedge", "cheese dairy cheddar"),
                Triple("🥑", "Avocado", "avocado guac toast healthy"),
                Triple("🥦", "Broccoli", "broccoli veggie green healthy"),
                Triple("🍎", "Red Apple", "apple fruit healthy red"),
                Triple("🍌", "Banana", "banana fruit yellow"),
                Triple("🍓", "Strawberry", "strawberry berry fruit sweet"),
                Triple("🍇", "Grapes", "grapes fruit wine purple"),
                Triple("🍉", "Watermelon", "watermelon summer fruit"),
                Triple("🍑", "Peach", "peach fruit sweet"),
                Triple("🥭", "Mango", "mango tropical fruit"),
                Triple("🍍", "Pineapple", "pineapple tropical fruit"),
                Triple("🍋", "Lemon", "lemon sour citrus yellow"),
                Triple("🍦", "Soft Ice Cream", "icecream cone dessert sweet"),
                Triple("🍩", "Doughnut", "donut sweet bakery glaze"),
                Triple("🍪", "Cookie", "cookie chocolate chip dessert"),
                Triple("🎂", "Birthday Cake", "cake birthday party candle"),
                Triple("🍰", "Shortcake", "cake slice dessert sweet"),
                Triple("🧁", "Cupcake", "cupcake sweet bakery frosting"),
                Triple("🍫", "Chocolate Bar", "chocolate candy sweet"),
                Triple("🍿", "Popcorn", "popcorn movie snack cinema"),
                Triple("☕", "Hot Beverage", "coffee tea morning cafe latte"),
                Triple("🍵", "Teacup", "tea matcha green calm"),
                Triple("🧋", "Bubble Tea", "boba milktea drink sweet"),
                Triple("🥤", "Cup With Straw", "soda drink juice cold"),
                Triple("🍺", "Beer Mug", "beer cheers pub drink"),
                Triple("🍷", "Wine Glass", "wine red dinner cheers"),
                Triple("🥂", "Clinking Glasses", "champagne toast cheers celebrate"),
                Triple("🍸", "Cocktail Glass", "martini cocktail drink bar")
            )
        )

        // --------------------------------------------------------------------
        // TRAVEL, PLACES & FLAGS
        // --------------------------------------------------------------------
        addAll(
            EmojiCategory.TRAVEL,
            listOf(
                Triple("✈️", "Airplane", "flight travel trip fly airport"),
                Triple("🚀", "Rocket", "rocket launch space ship fast blastoff"),
                Triple("🛸", "Flying Saucer", "ufo alien space"),
                Triple("🚗", "Automobile", "car drive roadtrip vehicle"),
                Triple("🚕", "Taxi", "taxi cab uber ride"),
                Triple("🚌", "Bus", "bus transit commute"),
                Triple("🚆", "Train", "train rail commute travel"),
                Triple("🚇", "Metro", "subway train city"),
                Triple("🚲", "Bicycle", "bike cycle ride fitness"),
                Triple("🛵", "Motor Scooter", "scooter vespa delivery"),
                Triple("🚢", "Ship", "cruise boat sea ocean"),
                Triple("⛵", "Sailboat", "sail boat wind ocean"),
                Triple("🚁", "Helicopter", "helicopter fly air"),
                Triple("🏠", "House", "home house live"),
                Triple("🏡", "House Garden", "home backyard suburban"),
                Triple("🏢", "Office Building", "work office city downtown"),
                Triple("🏥", "Hospital", "hospital doctor health"),
                Triple("🏫", "School", "school study class"),
                Triple("🏨", "Hotel", "hotel stay travel vacation"),
                Triple("🏖️", "Beach Umbrella", "beach summer vacation ocean sand"),
                Triple("🏔️", "Snow Mountain", "mountain hike peak ski"),
                Triple("🏕️", "Camping", "camp tent outdoors nature"),
                Triple("🌆", "Cityscape Dusk", "city skyline sunset"),
                Triple("🗺️", "World Map", "map travel explore directions"),
                Triple("🧭", "Compass", "navigate direction explore"),
                Triple("📍", "Round Pushpin", "location pin place address"),
                Triple("⏰", "Alarm Clock", "time wake morning reminder"),
                Triple("🌍", "Globe Europe Africa", "earth world planet global"),
                Triple("🌎", "Globe Americas", "earth world planet global"),
                Triple("🌏", "Globe Asia Australia", "earth world planet global"),
                Triple("🇺🇸", "United States Flag", "flag us usa america"),
                Triple("🇬🇧", "United Kingdom Flag", "flag uk britain england"),
                Triple("🇨🇦", "Canada Flag", "flag canada ca"),
                Triple("🇲🇽", "Mexico Flag", "flag mexico mx"),
                Triple("🇧🇷", "Brazil Flag", "flag brazil br"),
                Triple("🇫🇷", "France Flag", "flag france fr paris"),
                Triple("🇩🇪", "Germany Flag", "flag germany de berlin"),
                Triple("🇮🇹", "Italy Flag", "flag italy it rome"),
                Triple("🇪🇸", "Spain Flag", "flag spain es madrid"),
                Triple("🇳🇱", "Netherlands Flag", "flag netherlands dutch"),
                Triple("🇸🇪", "Sweden Flag", "flag sweden se"),
                Triple("🇨🇭", "Switzerland Flag", "flag switzerland ch"),
                Triple("🇮🇳", "India Flag", "flag india in"),
                Triple("🇯🇵", "Japan Flag", "flag japan jp tokyo"),
                Triple("🇰🇷", "South Korea Flag", "flag korea kr seoul"),
                Triple("🇨🇳", "China Flag", "flag china cn"),
                Triple("🇦🇺", "Australia Flag", "flag australia au"),
                Triple("🇳🇿", "New Zealand Flag", "flag new zealand nz"),
                Triple("🇺🇦", "Ukraine Flag", "flag ukraine ua"),
                Triple("🇵🇭", "Philippines Flag", "flag philippines ph")
            )
        )

        // --------------------------------------------------------------------
        // ACTIVITIES & CELEBRATIONS
        // --------------------------------------------------------------------
        addAll(
            EmojiCategory.ACTIVITIES,
            listOf(
                Triple("🎉", "Party Popper", "party confetti celebrate congrats yay"),
                Triple("🎊", "Confetti Ball", "celebrate party confetti"),
                Triple("🎈", "Balloon", "birthday party balloon fun"),
                Triple("🎁", "Wrapped Gift", "present gift birthday surprise"),
                Triple("🎆", "Fireworks", "fireworks newyear celebrate spark"),
                Triple("🎇", "Sparkler", "sparkle celebrate firework"),
                Triple("🧨", "Firecracker", "boom celebrate newyear"),
                Triple("🎀", "Ribbon", "bow cute gift"),
                Triple("🏆", "Trophy", "win champion award victory gold"),
                Triple("🥇", "1st Place Medal", "gold winner first champion"),
                Triple("🥈", "2nd Place Medal", "silver second medal"),
                Triple("🥉", "3rd Place Medal", "bronze third medal"),
                Triple("🏅", "Sports Medal", "award win honor"),
                Triple("⚽", "Soccer Ball", "soccer football sport goal"),
                Triple("🏀", "Basketball", "basketball hoop sport nba"),
                Triple("🏈", "American Football", "football nfl sport game"),
                Triple("⚾", "Baseball", "baseball sport game"),
                Triple("🎾", "Tennis", "tennis racket sport match"),
                Triple("🏐", "Volleyball", "volleyball beach sport"),
                Triple("⛳", "Flag in Hole", "golf sport course"),
                Triple("🏓", "Ping Pong", "tabletennis paddle game"),
                Triple("🎳", "Bowling", "bowling strike game"),
                Triple("🥊", "Boxing Glove", "boxing fight workout"),
                Triple("🎿", "Skis", "ski snow winter sport"),
                Triple("🏂", "Snowboarder", "snowboard winter mountain"),
                Triple("🏄", "Surfer", "surf beach wave ocean"),
                Triple("🚴", "Cyclist", "bike cycle race"),
                Triple("🎯", "Bullseye", "target goal exact hit"),
                Triple("🎮", "Video Game", "gaming controller play gamer"),
                Triple("🕹️", "Joystick", "arcade retro game"),
                Triple("🎲", "Game Die", "dice roll boardgame luck"),
                Triple("♟️", "Chess Pawn", "chess strategy boardgame"),
                Triple("🧩", "Puzzle Piece", "puzzle solve game fit"),
                Triple("🎨", "Artist Palette", "art paint draw creative"),
                Triple("🎬", "Clapper Board", "movie film cinema director"),
                Triple("🎤", "Microphone", "sing karaoke podcast voice"),
                Triple("🎧", "Headphone", "music audio listen podcast"),
                Triple("🎸", "Guitar", "music rock band instrument"),
                Triple("🎹", "Musical Keyboard", "piano music keys play"),
                Triple("🥁", "Drum", "drums beat rhythm music"),
                Triple("🎟️", "Admission Tickets", "ticket concert show event"),
                Triple("🎭", "Performing Arts", "theater drama masks")
            )
        )

        // --------------------------------------------------------------------
        // OBJECTS & TECH
        // --------------------------------------------------------------------
        addAll(
            EmojiCategory.OBJECTS,
            listOf(
                Triple("💡", "Light Bulb", "idea bright smart tip"),
                Triple("📱", "Mobile Phone", "phone smartphone text call app"),
                Triple("💻", "Laptop", "computer mac code work dev"),
                Triple("🖥️", "Desktop Computer", "pc monitor screen work"),
                Triple("⌨️", "Keyboard", "type computer keys"),
                Triple("🖱️", "Computer Mouse", "click cursor computer"),
                Triple("📷", "Camera", "photo picture snap camera"),
                Triple("📸", "Camera Flash", "photo selfie pic flash"),
                Triple("🎥", "Movie Camera", "video record film"),
                Triple("📺", "Television", "tv show watch screen"),
                Triple("📻", "Radio", "radio audio broadcast"),
                Triple("🔋", "Battery", "power charge energy"),
                Triple("🔌", "Electric Plug", "power charger outlet"),
                Triple("📞", "Telephone Receiver", "call phone talk"),
                Triple("📧", "E-Mail", "email inbox mail message"),
                Triple("📦", "Package", "box delivery parcel shipping"),
                Triple("📬", "Open Mailbox", "mail letter post"),
                Triple("📝", "Memo", "note write list edit"),
                Triple("📄", "Page Facing Up", "document file pdf doc"),
                Triple("📅", "Calendar", "date schedule event day"),
                Triple("📈", "Chart Increasing", "growth up stonks metrics"),
                Triple("📉", "Chart Decreasing", "down loss drop metrics"),
                Triple("📎", "Paperclip", "attach attachment file"),
                Triple("📌", "Pushpin", "pin save bookmark"),
                Triple("📚", "Books", "read study library book"),
                Triple("💰", "Money Bag", "cash rich dollar money"),
                Triple("💵", "Dollar Banknote", "money cash bill pay"),
                Triple("💳", "Credit Card", "card pay bank purchase"),
                Triple("🧾", "Receipt", "bill expense proof shop"),
                Triple("🛒", "Shopping Cart", "shop buy grocery cart"),
                Triple("🔑", "Key", "unlock password access secret"),
                Triple("🔐", "Locked With Key", "secure encrypt lock safe"),
                Triple("🔒", "Locked", "privacy secure lock"),
                Triple("🔓", "Unlocked", "open unlock"),
                Triple("🛡️", "Shield", "protect security defense safe"),
                Triple("🛠️", "Hammer Wrench", "tools fix build repair"),
                Triple("⚙️", "Gear", "settings config cog"),
                Triple("🔍", "Magnifying Glass", "search find zoom look"),
                Triple("⏰", "Stopwatch Alarm", "clock timer alert"),
                Triple("⏳", "Hourglass", "wait time loading soon"),
                Triple("💊", "Pill", "medicine health pharmacy"),
                Triple("🩹", "Adhesive Bandage", "bandaid heal care"),
                Triple("🧹", "Broom", "clean sweep tidy"),
                Triple("🗑️", "Wastebasket", "trash delete bin"),
                Triple("👑", "Crown", "king queen royal boss win"),
                Triple("💎", "Gem Stone", "diamond jewel luxury rare"),
                Triple("🕶️", "Dark Sunglasses", "shades cool sun style"),
                Triple("🎒", "Backpack", "bag school travel hike"),
                Triple("☂️", "Umbrella", "rain weather cover")
            )
        )
    }

    private val entryByEmoji: Map<String, EmojiEntry> by lazy {
        entries.associateBy { normalizeEmojiForCompare(it.emoji) }
    }

    /**
     * Searches emojis by keyword, name, category label, or direct emoji match.
     * When [category] is [EmojiCategory.RECENT], returns entries resolved from [recentEmojis].
     */
    fun search(
        query: String,
        category: EmojiCategory? = null,
        recentEmojis: List<String> = defaultRecentEmojis
    ): List<EmojiEntry> {
        val pool: List<EmojiEntry> = when (category) {
            EmojiCategory.RECENT -> {
                val base = recentEmojis
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinctBy { normalizeEmojiForCompare(it) }
                base.map { token ->
                    entryByEmoji[normalizeEmojiForCompare(token)] ?: EmojiEntry(
                        emoji = token,
                        name = "Recent Emoji",
                        keywords = "recent custom",
                        category = EmojiCategory.RECENT
                    )
                }
            }
            null -> entries
            else -> entries.filter { it.category == category }
        }

        val trimmed = query.trim().lowercase()
        if (trimmed.isEmpty()) return pool

        val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val matches = pool.mapNotNull { entry ->
            val nameLower = entry.name.lowercase()
            val keywordsLower = entry.keywords.lowercase()
            val catLower = entry.category.label.lowercase()
            val allMatch = tokens.all { token ->
                entry.emoji.contains(token) ||
                    nameLower.contains(token) ||
                    keywordsLower.contains(token) ||
                    catLower.contains(token)
            }
            if (!allMatch) return@mapNotNull null

            val score = when {
                entry.emoji == trimmed -> 0
                nameLower == trimmed -> 1
                nameLower.startsWith(trimmed) -> 2
                keywordsLower.split(' ').any { it == trimmed } -> 3
                nameLower.contains(trimmed) -> 4
                else -> 5
            }
            score to entry
        }
        return matches.sortedBy { it.first }.map { it.second }
    }

    /**
     * Returns the trimmed input if it is a valid custom emoji token (including ZWJ sequences,
     * skin tones, flags, and keycaps), or `null` otherwise.
     */
    fun extractCustomEmojiFromInput(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        return if (isEmojiToken(trimmed)) trimmed else null
    }
}
