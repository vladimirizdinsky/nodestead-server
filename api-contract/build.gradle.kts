plugins {
    alias(libs.plugins.nodestead.api.contract)
}

// Packages openapi.yaml as a resource so the server (and its tests) can read the contract.
// `./gradlew :api-contract:checkApiContract [-PapiBaseSpec=<spec of the target branch>]`
