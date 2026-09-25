package com.android.billingclient.api

/**
 * [ProductDetails]' JSON constructor is package-private, and Play ships no test double; a
 * helper declared in Play's own package is the one way to build a real one in a test.
 */
fun productDetailsFromJson(json: String): ProductDetails = ProductDetails(json)
