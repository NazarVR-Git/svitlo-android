package ua.svitlo.app

import org.json.JSONObject

internal enum class AddressField(val endpoint: String, val label: Int, val minimumQuery: Int) {
    City("cities", R.string.address_city, 3), Street("streets", R.string.address_street, 3),
    House("houses", R.string.address_house, 1),
}

internal data class AddressOption(val id: Int, val label: String) {
    fun encode() = "$id\n$label"

    companion object {
        fun decode(value: String?): AddressOption? {
            val id = value?.substringBefore('\n')?.toIntOrNull()?.takeIf { it > 0 } ?: return null
            val label = value.substringAfter('\n', "").takeIf(String::isNotBlank) ?: return null
            return AddressOption(id, label)
        }
    }
}

internal data class ServiceAddress(val city: AddressOption?, val street: AddressOption, val house: AddressOption) {
    val key get() = "${city?.id ?: 0}/${street.id}/${house.id}"
    val shortName get() = "${street.label} ${house.label}"

    fun encode() = JSONObject().put("city", city?.encode()).put("street", street.encode()).put("house", house.encode())

    companion object {
        fun decode(value: JSONObject?) = value?.let {
            val street = AddressOption.decode(it.optString("street")) ?: return null
            val house = AddressOption.decode(it.optString("house")) ?: return null
            ServiceAddress(AddressOption.decode(it.optString("city")), street, house)
        }
    }
}

internal data class YasnoArea(val region: Int, val operator: Int, val hasCities: Boolean) {
    val parameters get() = "regionId=$region&dsoId=$operator"
    val schedulePath get() = "regions/$region/dsos/$operator/planned-outages"
}
