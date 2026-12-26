package com.fetch.core.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Where something was made, as far as its clock goes: the country, and by how many minutes its clocks were ahead of UTC.
 * The time zone would name a city, which is nobody's business.
 */
@Serializable
data class PlaceW(@SerialName("c") val country: String = "", @SerialName("m") val minutes: Int = 0) {
    /** Null if there is no such place. */
    fun clean(): PlaceW? = takeIf { minutes in -12 * 60..14 * 60 }?.copy(country = country.takeIf { it.matches(COUNTRY) }.orEmpty())

    /** "Japan 17:34", the clock on the wall there. Null where clocks show the same as in [zone], so there is nothing to say. */
    fun clock(at: Long, zone: ZoneId = ZoneId.systemDefault()): String? {
        if (offset(at, zone) == minutes) return null
        val time = CLOCK.format(Instant.ofEpochMilli(at).atOffset(ZoneOffset.ofTotalSeconds(minutes * 60)))
        return (if (country.isEmpty()) "Local time" else Locale("", country).getDisplayCountry(Locale.ENGLISH)) + " " + time
    }

    companion object {
        private val COUNTRY = Regex("[A-Z]{2}")
        private val CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

        fun here(at: Long, zone: ZoneId = ZoneId.systemDefault()) = PlaceW(country(zone.id), offset(at, zone))

        private fun offset(at: Long, zone: ZoneId) = zone.rules.getOffset(Instant.ofEpochMilli(at)).totalSeconds / 60

        /** Empty for a zone without a country, like UTC. */
        fun country(zone: String): String = COUNTRIES[zone].orEmpty()

        private val COUNTRIES: Map<String, String> by lazy {
            val parts = mapOf('F' to "Africa", 'A' to "America", 'Q' to "Antarctica", 'R' to "Arctic", 'S' to "Asia", 'T' to "Atlantic", 'U' to "Australia", 'E' to "Europe", 'I' to "Indian", 'P' to "Pacific")
            ZONES.split(' ').flatMap { c -> c.substring(3).split(',').map { "${parts[it[0]]}/${it.substring(1)}" to c.take(2) } }.toMap()
        }

        /** Every time zone and its country, as Unicode has them. The first letter stands for the part of the world. */
        private const val ZONES =
            "AD:EAndorra AE:SDubai AF:SKabul AG:AAntigua AI:AAnguilla AL:ETirane AM:SYerevan AO:FLuanda " +
            "AQ:QCasey,QDavis,QDumontDUrville,QMawson,QMcMurdo,QPalmer,QRothera,QSouth_Pole,QSyowa,QTroll,QVostok " +
            "AR:AArgentina/Buenos_Aires,AArgentina/Catamarca,AArgentina/ComodRivadavia,AArgentina/Cordoba,AArgentina/Jujuy,AArgentina/La_Rioja,AArgentina/Mendoza,AArgentina/Rio_Gallegos,AArgentina/Salta,AArgentina/San_Juan,AArgentina/San_Luis,AArgentina/Tucuman,AArgentina/Ushuaia,ABuenos_Aires,ACatamarca,ACordoba,AJujuy,AMendoza,ARosario " +
            "AS:PPago_Pago,PSamoa AT:EVienna " +
            "AU:QMacquarie,UACT,UAdelaide,UBrisbane,UBroken_Hill,UCanberra,UCurrie,UDarwin,UEucla,UHobart,ULHI,ULindeman,ULord_Howe,UMelbourne,UNSW,UNorth,UPerth,UQueensland,USouth,USydney,UTasmania,UVictoria,UWest,UYancowinna " +
            "AW:AAruba AX:EMariehamn AZ:SBaku BA:ESarajevo BB:ABarbados BD:SDacca,SDhaka BE:EBrussels BF:FOuagadougou BG:ESofia BH:SBahrain BI:FBujumbura " +
            "BJ:FPorto-Novo BL:ASt_Barthelemy BM:TBermuda BN:SBrunei BO:ALa_Paz BQ:AKralendijk " +
            "BR:AAraguaina,ABahia,ABelem,ABoa_Vista,ACampo_Grande,ACuiaba,AEirunepe,AFortaleza,AMaceio,AManaus,ANoronha,APorto_Acre,APorto_Velho,ARecife,ARio_Branco,ASantarem,ASao_Paulo " +
            "BS:ANassau BT:SThimbu,SThimphu BW:FGaborone BY:EMinsk BZ:ABelize " +
            "CA:AAtikokan,ABlanc-Sablon,ACambridge_Bay,ACoral_Harbour,ACreston,ADawson,ADawson_Creek,AEdmonton,AFort_Nelson,AGlace_Bay,AGoose_Bay,AHalifax,AInuvik,AIqaluit,AMoncton,AMontreal,ANipigon,APangnirtung,ARainy_River,ARankin_Inlet,ARegina,AResolute,ASt_Johns,ASwift_Current,AThunder_Bay,AToronto,AVancouver,AWhitehorse,AWinnipeg,AYellowknife " +
            "CC:ICocos CD:FKinshasa,FLubumbashi CF:FBangui CG:FBrazzaville CH:EZurich CI:FAbidjan CK:PRarotonga CL:ACoyhaique,APunta_Arenas,ASantiago,PEaster " +
            "CM:FDouala CN:SChongqing,SChungking,SHarbin,SKashgar,SShanghai,SUrumqi CO:ABogota CR:ACosta_Rica CU:AHavana CV:TCape_Verde CW:ACuracao CX:IChristmas " +
            "CY:SFamagusta,SNicosia,ENicosia CZ:EPrague DE:EBerlin,EBusingen DJ:FDjibouti DK:ECopenhagen DM:ADominica DO:ASanto_Domingo DZ:FAlgiers " +
            "EC:AGuayaquil,PGalapagos EE:ETallinn EG:FCairo EH:FEl_Aaiun ER:FAsmara,FAsmera ES:FCeuta,TCanary,EMadrid ET:FAddis_Ababa FI:EHelsinki FJ:PFiji " +
            "FK:TStanley FM:PChuuk,PKosrae,PPohnpei,PPonape,PTruk,PYap FO:TFaeroe,TFaroe FR:EParis GA:FLibreville GB:EBelfast,ELondon GD:AGrenada GE:STbilisi " +
            "GF:ACayenne GG:EGuernsey GH:FAccra GI:EGibraltar GL:ADanmarkshavn,AGodthab,ANuuk,AScoresbysund,AThule GM:FBanjul GN:FConakry GP:AGuadeloupe GQ:FMalabo " +
            "GR:EAthens GS:TSouth_Georgia GT:AGuatemala GU:PGuam GW:FBissau GY:AGuyana HK:SHong_Kong HN:ATegucigalpa HR:EZagreb HT:APort-au-Prince HU:EBudapest " +
            "ID:SJakarta,SJayapura,SMakassar,SPontianak,SUjung_Pandang IE:EDublin IL:SJerusalem,STel_Aviv IM:EIsle_of_Man IN:SCalcutta,SKolkata IO:IChagos " +
            "IQ:SBaghdad IR:STehran IS:TReykjavik IT:ERome JE:EJersey JM:AJamaica JO:SAmman JP:STokyo KE:FNairobi KG:SBishkek KH:SPhnom_Penh " +
            "KI:PEnderbury,PKanton,PKiritimati,PTarawa KM:IComoro KN:ASt_Kitts KP:SPyongyang KR:SSeoul KW:SKuwait KY:ACayman " +
            "KZ:SAlmaty,SAqtau,SAqtobe,SAtyrau,SOral,SQostanay,SQyzylorda LA:SVientiane LB:SBeirut LC:ASt_Lucia LI:EVaduz LK:SColombo LR:FMonrovia LS:FMaseru " +
            "LT:EVilnius LU:ELuxembourg LV:ERiga LY:FTripoli MA:FCasablanca MC:EMonaco MD:EChisinau,ETiraspol ME:EPodgorica MF:AMarigot MG:IAntananarivo " +
            "MH:PKwajalein,PMajuro MK:ESkopje ML:FBamako,FTimbuktu MM:SRangoon,SYangon MN:SChoibalsan,SHovd,SUlaanbaatar,SUlan_Bator MO:SMacao,SMacau MP:PSaipan " +
            "MQ:AMartinique MR:FNouakchott MS:AMontserrat MT:EMalta MU:IMauritius MV:IMaldives MW:FBlantyre " +
            "MX:ABahia_Banderas,ACancun,AChihuahua,ACiudad_Juarez,AEnsenada,AHermosillo,AMatamoros,AMazatlan,AMerida,AMexico_City,AMonterrey,AOjinaga,ASanta_Isabel,ATijuana " +
            "MY:SKuala_Lumpur,SKuching MZ:FMaputo NA:FWindhoek NC:PNoumea NE:FNiamey NF:PNorfolk NG:FLagos NI:AManagua NL:EAmsterdam NO:EOslo " +
            "NP:SKathmandu,SKatmandu NR:PNauru NU:PNiue NZ:PAuckland,PChatham OM:SMuscat PA:APanama PE:ALima PF:PGambier,PMarquesas,PTahiti " +
            "PG:PBougainville,PPort_Moresby PH:SManila PK:SKarachi PL:EWarsaw PM:AMiquelon PN:PPitcairn PR:APuerto_Rico PS:SGaza,SHebron " +
            "PT:TAzores,TMadeira,ELisbon PW:PPalau PY:AAsuncion QA:SQatar RE:IReunion RO:EBucharest RS:EBelgrade " +
            "RU:SAnadyr,SBarnaul,SChita,SIrkutsk,SKamchatka,SKhandyga,SKrasnoyarsk,SMagadan,SNovokuznetsk,SNovosibirsk,SOmsk,SSakhalin,SSrednekolymsk,STomsk,SUst-Nera,SVladivostok,SYakutsk,SYekaterinburg,EAstrakhan,EKaliningrad,EKirov,EMoscow,ESamara,ESaratov,EUlyanovsk,EVolgograd " +
            "RW:FKigali SA:SRiyadh SB:PGuadalcanal SC:IMahe SD:FKhartoum SE:EStockholm SG:SSingapore SH:TSt_Helena SI:ELjubljana SJ:RLongyearbyen,TJan_Mayen " +
            "SK:EBratislava SL:FFreetown SM:ESan_Marino SN:FDakar SO:FMogadishu SR:AParamaribo SS:FJuba ST:FSao_Tome SV:AEl_Salvador SX:ALower_Princes SY:SDamascus " +
            "SZ:FMbabane TC:AGrand_Turk TD:FNdjamena TF:IKerguelen TG:FLome TH:SBangkok TJ:SDushanbe TK:PFakaofo TL:SDili TM:SAshgabat,SAshkhabad TN:FTunis " +
            "TO:PTongatapu TR:SIstanbul,EIstanbul TT:APort_of_Spain TV:PFunafuti TW:STaipei TZ:FDar_es_Salaam UA:EKiev,EKyiv,ESimferopol,EUzhgorod,EZaporozhye " +
            "UG:FKampala UM:PMidway,PWake " +
            "US:AAdak,AAnchorage,AAtka,ABoise,AChicago,ADenver,ADetroit,AFort_Wayne,AIndiana/Indianapolis,AIndiana/Knox,AIndiana/Marengo,AIndiana/Petersburg,AIndiana/Tell_City,AIndiana/Vevay,AIndiana/Vincennes,AIndiana/Winamac,AIndianapolis,AJuneau,AKentucky/Louisville,AKentucky/Monticello,AKnox_IN,ALos_Angeles,ALouisville,AMenominee,AMetlakatla,ANew_York,ANome,ANorth_Dakota/Beulah,ANorth_Dakota/Center,ANorth_Dakota/New_Salem,APhoenix,AShiprock,ASitka,AYakutat,PHonolulu,PJohnston " +
            "UY:AMontevideo UZ:SSamarkand,STashkent VA:EVatican VC:ASt_Vincent VE:ACaracas VG:ATortola VI:ASt_Thomas,AVirgin VN:SHo_Chi_Minh,SSaigon VU:PEfate " +
            "WF:PWallis WS:PApia YE:SAden YT:IMayotte ZA:FJohannesburg ZM:FLusaka ZW:FHarare"
    }
}
