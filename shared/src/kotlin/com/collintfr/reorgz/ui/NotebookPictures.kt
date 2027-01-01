package com.collintfr.reorgz.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.Help
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Agriculture
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.Anchor
import androidx.compose.material.icons.filled.Apartment
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.BakeryDining
import androidx.compose.material.icons.filled.Balance
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Bathtub
import androidx.compose.material.icons.filled.BeachAccess
import androidx.compose.material.icons.filled.Bed
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Biotech
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Cabin
import androidx.compose.material.icons.filled.Cake
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Celebration
import androidx.compose.material.icons.filled.Chair
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.ChildFriendly
import androidx.compose.material.icons.filled.Church
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Coffee
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.Construction
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Cookie
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Diamond
import androidx.compose.material.icons.filled.DirectionsBoat
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Diversity3
import androidx.compose.material.icons.filled.DownhillSkiing
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Egg
import androidx.compose.material.icons.filled.Elderly
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.EmojiNature
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Factory
import androidx.compose.material.icons.filled.FamilyRestroom
import androidx.compose.material.icons.filled.Fastfood
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Forest
import androidx.compose.material.icons.filled.FormatPaint
import androidx.compose.material.icons.filled.FreeBreakfast
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.GolfCourse
import androidx.compose.material.icons.filled.Grass
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Handshake
import androidx.compose.material.icons.filled.Handyman
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Hiking
import androidx.compose.material.icons.filled.HistoryEdu
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Hotel
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Icecream
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Kitchen
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.LocalFlorist
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.LocalGroceryStore
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.LocalLaundryService
import androidx.compose.material.icons.filled.LocalLibrary
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.LocalPizza
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.LocationCity
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Luggage
import androidx.compose.material.icons.filled.LunchDining
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.MonitorWeight
import androidx.compose.material.icons.filled.Mosque
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.OutdoorGrill
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Park
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PestControlRodent
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Piano
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Pool
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.RamenDining
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Sailing
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.SetMeal
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.SoupKitchen
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.SportsBar
import androidx.compose.material.icons.filled.SportsBaseball
import androidx.compose.material.icons.filled.SportsBasketball
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.SportsFootball
import androidx.compose.material.icons.filled.SportsMartialArts
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.SportsTennis
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Store
import androidx.compose.material.icons.filled.Synagogue
import androidx.compose.material.icons.filled.TempleBuddhist
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material.icons.filled.TheaterComedy
import androidx.compose.material.icons.filled.Toys
import androidx.compose.material.icons.filled.TrackChanges
import androidx.compose.material.icons.filled.Train
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material.icons.filled.Umbrella
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VolunteerActivism
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.Weekend
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WineBar
import androidx.compose.material.icons.filled.Work
import androidx.compose.ui.graphics.vector.ImageVector
import com.collintfr.reorgz.R

/** One icon for a notebook. The org file holds the [id], so never change an id that shipped. */
class NotebookPicture(val id: String, val name: Int, private val draw: () -> ImageVector) {
    /** Android builds an icon the first time something asks for it, so the long list costs nothing at the start. */
    val icon: ImageVector get() = draw()
}

/** Every icon that a notebook can have, by group. */
object NotebookPictures {
    const val USUAL = "book"

    val groups: Map<Int, List<NotebookPicture>> = linkedMapOf(
        R.string.icons_home to listOf(
            NotebookPicture("home", R.string.icon_home) { Icons.Default.Home },
            NotebookPicture("apartment", R.string.icon_apartment) { Icons.Default.Apartment },
            NotebookPicture("bedroom", R.string.icon_bedroom) { Icons.Default.Bed },
            NotebookPicture("bathroom", R.string.icon_bathroom) { Icons.Default.Bathtub },
            NotebookPicture("kitchen", R.string.icon_kitchen) { Icons.Default.Kitchen },
            NotebookPicture("sofa", R.string.icon_sofa) { Icons.Default.Weekend },
            NotebookPicture("chair", R.string.icon_chair) { Icons.Default.Chair },
            NotebookPicture("laundry", R.string.icon_laundry) { Icons.Default.LocalLaundryService },
            NotebookPicture("cleaning", R.string.icon_cleaning) { Icons.Default.CleaningServices },
            NotebookPicture("tools", R.string.icon_tools) { Icons.Default.Build },
            NotebookPicture("hammer", R.string.icon_hammer) { Icons.Default.Handyman },
            NotebookPicture("paint", R.string.icon_paint) { Icons.Default.FormatPaint },
            NotebookPicture("key", R.string.icon_key) { Icons.Default.Key },
            NotebookPicture("lock", R.string.icon_lock) { Icons.Default.Lock },
            NotebookPicture("trash", R.string.icon_trash) { Icons.Default.Delete },
            NotebookPicture("power", R.string.icon_power) { Icons.Default.Bolt },
            NotebookPicture("water", R.string.icon_water) { Icons.Default.WaterDrop },
            NotebookPicture("fire", R.string.icon_fire) { Icons.Default.LocalFireDepartment },
        ),
        R.string.icons_work to listOf(
            NotebookPicture("work", R.string.icon_work) { Icons.Default.Work },
            NotebookPicture("office", R.string.icon_office) { Icons.Default.Business },
            NotebookPicture("factory", R.string.icon_factory) { Icons.Default.Factory },
            NotebookPicture("store", R.string.icon_store) { Icons.Default.Store },
            NotebookPicture("meeting", R.string.icon_meeting) { Icons.Default.Groups },
            NotebookPicture("chart", R.string.icon_chart) { Icons.Default.BarChart },
            NotebookPicture("trend", R.string.icon_trend) { Icons.AutoMirrored.Filled.TrendingUp },
            NotebookPicture("money", R.string.icon_money) { Icons.Default.AttachMoney },
            NotebookPicture("bank", R.string.icon_bank) { Icons.Default.AccountBalance },
            NotebookPicture("savings", R.string.icon_savings) { Icons.Default.Savings },
            NotebookPicture("wallet", R.string.icon_wallet) { Icons.Default.AccountBalanceWallet },
            NotebookPicture("card", R.string.icon_card) { Icons.Default.CreditCard },
            NotebookPicture("receipt", R.string.icon_receipt) { Icons.Default.Receipt },
            NotebookPicture("shopping", R.string.icon_shopping) { Icons.Default.ShoppingCart },
            NotebookPicture("bag", R.string.icon_bag) { Icons.Default.ShoppingBag },
            NotebookPicture("package", R.string.icon_package) { Icons.Default.Inventory2 },
            NotebookPicture("delivery", R.string.icon_delivery) { Icons.Default.LocalShipping },
            NotebookPicture("law", R.string.icon_law) { Icons.Default.Gavel },
            NotebookPicture("contract", R.string.icon_contract) { Icons.Default.Handshake },
            NotebookPicture("building", R.string.icon_building) { Icons.Default.Construction },
            NotebookPicture("badge", R.string.icon_badge) { Icons.Default.Badge },
        ),
        R.string.icons_study to listOf(
            NotebookPicture("book", R.string.icon_book) { Icons.AutoMirrored.Filled.MenuBook },
            NotebookPicture("school", R.string.icon_school) { Icons.Default.School },
            NotebookPicture("library", R.string.icon_library) { Icons.Default.LocalLibrary },
            NotebookPicture("science", R.string.icon_science) { Icons.Default.Science },
            NotebookPicture("biotech", R.string.icon_biotech) { Icons.Default.Biotech },
            NotebookPicture("math", R.string.icon_math) { Icons.Default.Calculate },
            NotebookPicture("language", R.string.icon_language) { Icons.Default.Translate },
            NotebookPicture("writing", R.string.icon_writing) { Icons.Default.Edit },
            NotebookPicture("article", R.string.icon_article) { Icons.AutoMirrored.Filled.Article },
            NotebookPicture("news", R.string.icon_news) { Icons.Default.Newspaper },
            NotebookPicture("history", R.string.icon_history) { Icons.Default.HistoryEdu },
            NotebookPicture("idea", R.string.icon_idea) { Icons.Default.Lightbulb },
            NotebookPicture("mind", R.string.icon_mind) { Icons.Default.Psychology },
            NotebookPicture("puzzle", R.string.icon_puzzle) { Icons.Default.Extension },
            NotebookPicture("code", R.string.icon_code) { Icons.Default.Code },
            NotebookPicture("terminal", R.string.icon_terminal) { Icons.Default.Terminal },
            NotebookPicture("bug", R.string.icon_bug) { Icons.Default.BugReport },
            NotebookPicture("data", R.string.icon_data) { Icons.Default.Storage },
            NotebookPicture("robot", R.string.icon_robot) { Icons.Default.SmartToy },
            NotebookPicture("rocket", R.string.icon_rocket) { Icons.Default.RocketLaunch },
        ),
        R.string.icons_health to listOf(
            NotebookPicture("health", R.string.icon_health) { Icons.Default.LocalHospital },
            NotebookPicture("medicine", R.string.icon_medicine) { Icons.Default.Medication },
            NotebookPicture("heartbeat", R.string.icon_heartbeat) { Icons.Default.MonitorHeart },
            NotebookPicture("therapy", R.string.icon_therapy) { Icons.Default.SelfImprovement },
            NotebookPicture("spa", R.string.icon_spa) { Icons.Default.Spa },
            NotebookPicture("sleep", R.string.icon_sleep) { Icons.Default.Bedtime },
            NotebookPicture("weight", R.string.icon_weight) { Icons.Default.MonitorWeight },
            NotebookPicture("fitness", R.string.icon_fitness) { Icons.Default.FitnessCenter },
            NotebookPicture("running", R.string.icon_running) { Icons.AutoMirrored.Filled.DirectionsRun },
            NotebookPicture("walking", R.string.icon_walking) { Icons.AutoMirrored.Filled.DirectionsWalk },
            NotebookPicture("hiking", R.string.icon_hiking) { Icons.Default.Hiking },
            NotebookPicture("cycling", R.string.icon_cycling) { Icons.AutoMirrored.Filled.DirectionsBike },
            NotebookPicture("swimming", R.string.icon_swimming) { Icons.Default.Pool },
            NotebookPicture("skiing", R.string.icon_skiing) { Icons.Default.DownhillSkiing },
            NotebookPicture("soccer", R.string.icon_soccer) { Icons.Default.SportsSoccer },
            NotebookPicture("basketball", R.string.icon_basketball) { Icons.Default.SportsBasketball },
            NotebookPicture("football", R.string.icon_football) { Icons.Default.SportsFootball },
            NotebookPicture("baseball", R.string.icon_baseball) { Icons.Default.SportsBaseball },
            NotebookPicture("tennis", R.string.icon_tennis) { Icons.Default.SportsTennis },
            NotebookPicture("golf", R.string.icon_golf) { Icons.Default.GolfCourse },
            NotebookPicture("martial", R.string.icon_martial) { Icons.Default.SportsMartialArts },
        ),
        R.string.icons_food to listOf(
            NotebookPicture("food", R.string.icon_food) { Icons.Default.Restaurant },
            NotebookPicture("cooking", R.string.icon_cooking) { Icons.Default.OutdoorGrill },
            NotebookPicture("soup", R.string.icon_soup) { Icons.Default.SoupKitchen },
            NotebookPicture("breakfast", R.string.icon_breakfast) { Icons.Default.FreeBreakfast },
            NotebookPicture("coffee", R.string.icon_coffee) { Icons.Default.Coffee },
            NotebookPicture("bakery", R.string.icon_bakery) { Icons.Default.BakeryDining },
            NotebookPicture("pizza", R.string.icon_pizza) { Icons.Default.LocalPizza },
            NotebookPicture("fastfood", R.string.icon_fastfood) { Icons.Default.Fastfood },
            NotebookPicture("lunch", R.string.icon_lunch) { Icons.Default.LunchDining },
            NotebookPicture("noodles", R.string.icon_noodles) { Icons.Default.RamenDining },
            NotebookPicture("egg", R.string.icon_egg) { Icons.Default.Egg },
            NotebookPicture("cake", R.string.icon_cake) { Icons.Default.Cake },
            NotebookPicture("cookie", R.string.icon_cookie) { Icons.Default.Cookie },
            NotebookPicture("icecream", R.string.icon_icecream) { Icons.Default.Icecream },
            NotebookPicture("wine", R.string.icon_wine) { Icons.Default.WineBar },
            NotebookPicture("beer", R.string.icon_beer) { Icons.Default.SportsBar },
            NotebookPicture("groceries", R.string.icon_groceries) { Icons.Default.LocalGroceryStore },
        ),
        R.string.icons_travel to listOf(
            NotebookPicture("travel", R.string.icon_travel) { Icons.Default.Luggage },
            NotebookPicture("flight", R.string.icon_flight) { Icons.Default.Flight },
            NotebookPicture("car", R.string.icon_car) { Icons.Default.DirectionsCar },
            NotebookPicture("bus", R.string.icon_bus) { Icons.Default.DirectionsBus },
            NotebookPicture("train", R.string.icon_train) { Icons.Default.Train },
            NotebookPicture("boat", R.string.icon_boat) { Icons.Default.DirectionsBoat },
            NotebookPicture("sailing", R.string.icon_sailing) { Icons.Default.Sailing },
            NotebookPicture("motorbike", R.string.icon_motorbike) { Icons.Default.TwoWheeler },
            NotebookPicture("fuel", R.string.icon_fuel) { Icons.Default.LocalGasStation },
            NotebookPicture("map", R.string.icon_map) { Icons.Default.Map },
            NotebookPicture("place", R.string.icon_place) { Icons.Default.Place },
            NotebookPicture("compass", R.string.icon_compass) { Icons.Default.Explore },
            NotebookPicture("world", R.string.icon_world) { Icons.Default.Public },
            NotebookPicture("hotel", R.string.icon_hotel) { Icons.Default.Hotel },
            NotebookPicture("camping", R.string.icon_camping) { Icons.Default.Cabin },
            NotebookPicture("beach", R.string.icon_beach) { Icons.Default.BeachAccess },
            NotebookPicture("mountain", R.string.icon_mountain) { Icons.Default.Terrain },
            NotebookPicture("city", R.string.icon_city) { Icons.Default.LocationCity },
            NotebookPicture("church", R.string.icon_church) { Icons.Default.Church },
            NotebookPicture("mosque", R.string.icon_mosque) { Icons.Default.Mosque },
            NotebookPicture("synagogue", R.string.icon_synagogue) { Icons.Default.Synagogue },
            NotebookPicture("temple", R.string.icon_temple) { Icons.Default.TempleBuddhist },
        ),
        R.string.icons_nature to listOf(
            NotebookPicture("garden", R.string.icon_garden) { Icons.Default.LocalFlorist },
            NotebookPicture("plant", R.string.icon_plant) { Icons.Default.Grass },
            NotebookPicture("leaf", R.string.icon_leaf) { Icons.Default.Eco },
            NotebookPicture("tree", R.string.icon_tree) { Icons.Default.Park },
            NotebookPicture("forest", R.string.icon_forest) { Icons.Default.Forest },
            NotebookPicture("farm", R.string.icon_farm) { Icons.Default.Agriculture },
            NotebookPicture("pet", R.string.icon_pet) { Icons.Default.Pets },
            NotebookPicture("mouse", R.string.icon_mouse) { Icons.Default.PestControlRodent },
            NotebookPicture("insect", R.string.icon_insect) { Icons.Default.EmojiNature },
            NotebookPicture("fish", R.string.icon_fish) { Icons.Default.SetMeal },
            NotebookPicture("sun", R.string.icon_sun) { Icons.Default.WbSunny },
            NotebookPicture("cloud", R.string.icon_cloud) { Icons.Default.Cloud },
            NotebookPicture("snow", R.string.icon_snow) { Icons.Default.AcUnit },
            NotebookPicture("umbrella", R.string.icon_umbrella) { Icons.Default.Umbrella },
            NotebookPicture("night", R.string.icon_night) { Icons.Default.NightsStay },
            NotebookPicture("waves", R.string.icon_waves) { Icons.Default.Waves },
        ),
        R.string.icons_people to listOf(
            NotebookPicture("person", R.string.icon_person) { Icons.Default.Person },
            NotebookPicture("family", R.string.icon_family) { Icons.Default.FamilyRestroom },
            NotebookPicture("friends", R.string.icon_friends) { Icons.Default.Group },
            NotebookPicture("baby", R.string.icon_baby) { Icons.Default.ChildCare },
            NotebookPicture("child", R.string.icon_child) { Icons.Default.ChildFriendly },
            NotebookPicture("elder", R.string.icon_elder) { Icons.Default.Elderly },
            NotebookPicture("heart", R.string.icon_heart) { Icons.Default.Favorite },
            NotebookPicture("community", R.string.icon_community) { Icons.Default.Diversity3 },
            NotebookPicture("volunteer", R.string.icon_volunteer) { Icons.Default.VolunteerActivism },
            NotebookPicture("party", R.string.icon_party) { Icons.Default.Celebration },
            NotebookPicture("gift", R.string.icon_gift) { Icons.Default.CardGiftcard },
            NotebookPicture("smile", R.string.icon_smile) { Icons.Default.EmojiEmotions },
            NotebookPicture("chat", R.string.icon_chat) { Icons.AutoMirrored.Filled.Chat },
            NotebookPicture("mail", R.string.icon_mail) { Icons.Default.Email },
            NotebookPicture("phone", R.string.icon_phone) { Icons.Default.Phone },
        ),
        R.string.icons_fun to listOf(
            NotebookPicture("music", R.string.icon_music) { Icons.Default.MusicNote },
            NotebookPicture("piano", R.string.icon_piano) { Icons.Default.Piano },
            NotebookPicture("headphones", R.string.icon_headphones) { Icons.Default.Headphones },
            NotebookPicture("mic", R.string.icon_mic) { Icons.Default.Mic },
            NotebookPicture("radio", R.string.icon_radio) { Icons.Default.Radio },
            NotebookPicture("movie", R.string.icon_movie) { Icons.Default.Movie },
            NotebookPicture("tv", R.string.icon_tv) { Icons.Default.Tv },
            NotebookPicture("theater", R.string.icon_theater) { Icons.Default.TheaterComedy },
            NotebookPicture("camera", R.string.icon_camera) { Icons.Default.PhotoCamera },
            NotebookPicture("photo", R.string.icon_photo) { Icons.Default.Image },
            NotebookPicture("art", R.string.icon_art) { Icons.Default.Palette },
            NotebookPicture("brush", R.string.icon_brush) { Icons.Default.Brush },
            NotebookPicture("craft", R.string.icon_craft) { Icons.Default.ContentCut },
            NotebookPicture("clothes", R.string.icon_clothes) { Icons.Default.Checkroom },
            NotebookPicture("jewel", R.string.icon_jewel) { Icons.Default.Diamond },
            NotebookPicture("game", R.string.icon_game) { Icons.Default.SportsEsports },
            NotebookPicture("dice", R.string.icon_dice) { Icons.Default.Casino },
            NotebookPicture("toys", R.string.icon_toys) { Icons.Default.Toys },
            NotebookPicture("trophy", R.string.icon_trophy) { Icons.Default.EmojiEvents },
            NotebookPicture("ticket", R.string.icon_ticket) { Icons.Default.ConfirmationNumber },
            NotebookPicture("magic", R.string.icon_magic) { Icons.Default.AutoFixHigh },
        ),
        R.string.icons_signs to listOf(
            NotebookPicture("star", R.string.icon_star) { Icons.Default.Star },
            NotebookPicture("flag", R.string.icon_flag) { Icons.Default.Flag },
            NotebookPicture("bookmark", R.string.icon_bookmark) { Icons.Default.Bookmark },
            NotebookPicture("tag", R.string.icon_tag) { Icons.Default.LocalOffer },
            NotebookPicture("pin", R.string.icon_pin) { Icons.Default.PushPin },
            NotebookPicture("inbox", R.string.icon_inbox) { Icons.Default.Inbox },
            NotebookPicture("folder", R.string.icon_folder) { Icons.Default.Folder },
            NotebookPicture("archive", R.string.icon_archive) { Icons.Default.Archive },
            NotebookPicture("list", R.string.icon_list) { Icons.Default.Checklist },
            NotebookPicture("calendar", R.string.icon_calendar) { Icons.Default.CalendarMonth },
            NotebookPicture("clock", R.string.icon_clock) { Icons.Default.Schedule },
            NotebookPicture("alarm", R.string.icon_alarm) { Icons.Default.Alarm },
            NotebookPicture("hourglass", R.string.icon_hourglass) { Icons.Default.HourglassEmpty },
            NotebookPicture("repeat", R.string.icon_repeat) { Icons.Default.Repeat },
            NotebookPicture("warning", R.string.icon_warning) { Icons.Default.Warning },
            NotebookPicture("question", R.string.icon_question) { Icons.AutoMirrored.Filled.Help },
            NotebookPicture("shield", R.string.icon_shield) { Icons.Default.Shield },
            NotebookPicture("private", R.string.icon_private) { Icons.Default.VisibilityOff },
            NotebookPicture("computer", R.string.icon_computer) { Icons.Default.Computer },
            NotebookPicture("smartphone", R.string.icon_smartphone) { Icons.Default.Smartphone },
            NotebookPicture("watch", R.string.icon_watch) { Icons.Default.Watch },
            NotebookPicture("printer", R.string.icon_printer) { Icons.Default.Print },
            NotebookPicture("wifi", R.string.icon_wifi) { Icons.Default.Wifi },
            NotebookPicture("anchor", R.string.icon_anchor) { Icons.Default.Anchor },
            NotebookPicture("infinity", R.string.icon_infinity) { Icons.Default.AllInclusive },
            NotebookPicture("balance", R.string.icon_balance) { Icons.Default.Balance },
            NotebookPicture("target", R.string.icon_target) { Icons.Default.TrackChanges },
            NotebookPicture("eye", R.string.icon_eye) { Icons.Default.Visibility },
        ),
    )
    private val byId = groups.values.flatten().associateBy { it.id }

    /** The usual icon stands in for one that this version doesn't know. */
    fun of(id: String?): NotebookPicture = byId[id] ?: byId.getValue(USUAL)
}
