rootProject.name = "massif"

include("consensus")
project(":consensus").projectDir = file("src/java/consensus")
include("openbao")
project(":openbao").projectDir = file("src/java/openbao")
include("login")
project(":login").projectDir = file("src/java/login")
