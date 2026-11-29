import { ethers } from "hardhat";
import * as fs from "fs";
import * as path from "path";

async function main() {
    const [deployer] = await ethers.getSigners();
    console.log("Deploying FinGuardTestUSDC with Treasury account:", deployer.address);

    // Grab the exact confirmed nonce to overwrite the stuck earlier attempt
    const confirmedNonce = await ethers.provider.getTransactionCount(deployer.address, "latest");
    console.log("Overwriting stuck nonce:", confirmedNonce);

    const feeOverrides = {
        nonce: confirmedNonce,
        maxPriorityFeePerGas: ethers.parseUnits("40", "gwei"),
        maxFeePerGas: ethers.parseUnits("60", "gwei"),
    };

    console.log("Sending contract deployment transaction...");
    const token = await ethers.deployContract("FinGuardTestUSDC", feeOverrides);
    console.log("Deployment Tx Hash:", token.deploymentTransaction()?.hash);

    await token.waitForDeployment();
    const tokenAddress = await token.getAddress();
    console.log("FinGuardTestUSDC (tUSDC) deployed to:", tokenAddress);

    console.log("Minting 1,000,000 tUSDC to Treasury...");
    const mintAmount = ethers.parseUnits("1000000", 6);
    const mintTx = await token.mint(deployer.address, mintAmount, {
        nonce: confirmedNonce + 1,
        maxPriorityFeePerGas: ethers.parseUnits("40", "gwei"),
        maxFeePerGas: ethers.parseUnits("60", "gwei"),
    });
    await mintTx.wait();
    console.log("Successfully minted 1,000,000 tUSDC to Treasury!");

    const outFile = path.join(__dirname, "..", "deployments", "amoy.json");
    fs.writeFileSync(
        outFile,
        JSON.stringify({ token: tokenAddress, chainId: 80002 }, null, 2)
    );
    console.log("Saved contract address to deployments/amoy.json");
}

main().catch((error) => {
    console.error(error);
    process.exitCode = 1;
});