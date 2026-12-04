"""Interactive slash command for Talaria's disposable Gateway tests."""


def register(ctx):
    def pick(arg):
        chosen = ctx.ask_choice("Talaria fixture question", ["Red", "Blue"])
        return "Talaria choice " + str(chosen)

    ctx.register_command("talaria-pick", pick, description="Talaria question fixture")
